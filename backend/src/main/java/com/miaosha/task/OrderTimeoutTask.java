package com.miaosha.task;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.miaosha.config.AppProperties;
import com.miaosha.config.LuaScripts;
import com.miaosha.entity.MiaoshaOrder;
import com.miaosha.entity.OrderInfo;
import com.miaosha.mapper.MiaoshaGoodsMapper;
import com.miaosha.mapper.MiaoshaOrderMapper;
import com.miaosha.mapper.OrderInfoMapper;
import com.miaosha.service.LocalSoldOutCache;
import com.miaosha.util.RedisKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 订单超时未支付自动取消：状态 0 -> 2，回补 DB 与 Redis 库存，释放购买资格
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderTimeoutTask {

    private final OrderInfoMapper orderInfoMapper;
    private final MiaoshaOrderMapper miaoshaOrderMapper;
    private final MiaoshaGoodsMapper miaoshaGoodsMapper;
    private final StringRedisTemplate redisTemplate;
    private final LuaScripts luaScripts;
    private final AppProperties appProperties;
    private final LocalSoldOutCache soldOutCache;

    @Scheduled(fixedDelayString = "${app.order.timeout-scan-millis:60000}",
            initialDelayString = "${app.order.timeout-scan-millis:60000}")
    @Transactional(rollbackFor = Exception.class)
    public void cancelTimeoutOrders() {
        LocalDateTime deadline = LocalDateTime.now().minusMinutes(appProperties.getOrder().getTimeoutMinutes());
        List<OrderInfo> timeoutOrders = orderInfoMapper.selectList(new LambdaQueryWrapper<OrderInfo>()
                .eq(OrderInfo::getStatus, OrderInfo.STATUS_UNPAID)
                .lt(OrderInfo::getCreateDate, deadline)
                .last("LIMIT 200"));
        if (timeoutOrders.isEmpty()) {
            return;
        }
        for (OrderInfo order : timeoutOrders) {
            // 仅未支付订单可取消：并发下只有一个线程能更新成功
            int updated = orderInfoMapper.cancelIfUnpaid(order.getId());
            if (updated == 0) {
                continue;
            }
            Long goodsId = order.getGoodsId();
            Long userId = order.getUserId();
            // 1) 回补 DB 库存
            miaoshaGoodsMapper.restoreStock(goodsId);
            // 2) 删除秒杀订单记录，释放“同一用户同一商品”唯一索引，允许用户重新抢购
            miaoshaOrderMapper.delete(new LambdaQueryWrapper<MiaoshaOrder>()
                    .eq(MiaoshaOrder::getOrderId, order.getId()));
            // 3) 回补 Redis 库存、移除已购标记、清理售罄标记与结果缓存
            redisTemplate.execute(luaScripts.getStockRestore(),
                    java.util.List.of(RedisKeys.stock(goodsId), RedisKeys.bought(goodsId)),
                    String.valueOf(userId), "1");
            soldOutCache.clear(goodsId);
            redisTemplate.delete(RedisKeys.result(userId, goodsId));
            log.info("订单超时取消 orderId={} userId={} goodsId={}", order.getId(), userId, goodsId);
        }
    }
}
