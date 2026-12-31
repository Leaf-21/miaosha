package com.miaosha.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.miaosha.config.AppProperties;
import com.miaosha.config.LuaScripts;
import com.miaosha.service.MiaoshaService;
import com.miaosha.util.RedisKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * 秒杀下单消费者：多线程 BRPOP 消费 Redis List 队列（LPUSH 入队 + BRPOP 出队 = FIFO），
 * 事务内创建订单；失败时回补 Redis 库存与已购标记，保证最终一致。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MiaoshaConsumer implements SmartLifecycle {

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final AppProperties appProperties;
    private final MiaoshaService miaoshaService;
    private final LuaScripts luaScripts;

    private final List<Thread> workers = new CopyOnWriteArrayList<>();
    private volatile boolean running = false;

    @Override
    public void start() {
        if (running) {
            return;
        }
        running = true;
        int threads = Math.max(1, appProperties.getMiaosha().getConsumerThreads());
        for (int i = 0; i < threads; i++) {
            Thread worker = new Thread(this::consumeLoop, "miaosha-consumer-" + i);
            worker.setDaemon(true);
            worker.start();
            workers.add(worker);
        }
        log.info("秒杀下单消费者已启动，线程数={} 队列={}", threads, appProperties.getMiaosha().getQueueKey());
    }

    private void consumeLoop() {
        String queueKey = appProperties.getMiaosha().getQueueKey();
        while (running) {
            try {
                String json = redisTemplate.opsForList().rightPop(queueKey, 2, TimeUnit.SECONDS);
                if (json == null) {
                    continue;
                }
                MiaoshaMessage message = objectMapper.readValue(json, MiaoshaMessage.class);
                handle(message);
            } catch (Exception e) {
                if (running) {
                    log.error("消费秒杀消息异常", e);
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }
    }

    private void handle(MiaoshaMessage message) {
        Long userId = message.getUserId();
        Long goodsId = message.getGoodsId();
        try {
            ProcessOutcome outcome = miaoshaService.processOrder(message);
            if (outcome == ProcessOutcome.DUPLICATE) {
                // DB 已有订单：本次消息多扣了一次 Redis 库存，回补库存但保留已购标记
                restoreRedisStock(goodsId, userId, false);
            }
            // SOLD_OUT：service 已把 Redis 库存归零并标记售罄，无需回补
        } catch (DataIntegrityViolationException e) {
            // 唯一索引 (user_id, goods_id) 冲突：事务已回滚（DB 库存未扣），修正结果并回补 Redis 库存
            log.warn("秒杀订单唯一索引冲突，按重复下单处理 userId={} goodsId={}", userId, goodsId);
            miaoshaService.markDuplicateSuccess(userId, goodsId);
            restoreRedisStock(goodsId, userId, false);
        } catch (Exception e) {
            log.error("处理秒杀下单失败，回补 Redis 库存 userId={} goodsId={}", userId, goodsId, e);
            restoreRedisStock(goodsId, userId, true);
            miaoshaService.setResultFail(userId, goodsId, "系统繁忙，请稍后重试");
        }
    }

    /**
     * 回补 Redis 库存（Lua 原子：库存 INCR + 可选移除已购标记）
     */
    private void restoreRedisStock(Long goodsId, Long userId, boolean removeBought) {
        try {
            redisTemplate.execute(luaScripts.getStockRestore(),
                    List.of(RedisKeys.stock(goodsId), RedisKeys.bought(goodsId)),
                    String.valueOf(userId), removeBought ? "1" : "0");
            if (removeBought) {
                miaoshaService.clearSoldOutMarker(goodsId);
            }
        } catch (Exception e) {
            log.error("回补 Redis 库存失败 goodsId={} userId={}", goodsId, userId, e);
        }
    }

    @Override
    public void stop() {
        running = false;
        for (Thread worker : workers) {
            worker.interrupt();
        }
        workers.clear();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        // 最后启动、最先停止：应用关闭时先停消费者，再销毁数据源等基础设施
        return Integer.MAX_VALUE;
    }
}
