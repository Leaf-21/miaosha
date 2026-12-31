package com.miaosha.task;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.miaosha.config.AppProperties;
import com.miaosha.config.LuaScripts;
import com.miaosha.entity.MiaoshaGoods;
import com.miaosha.entity.MiaoshaOrder;
import com.miaosha.entity.OrderInfo;
import com.miaosha.entity.StockFlow;
import com.miaosha.mapper.MiaoshaGoodsMapper;
import com.miaosha.mapper.MiaoshaOrderMapper;
import com.miaosha.mapper.OrderInfoMapper;
import com.miaosha.mapper.StockFlowMapper;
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
 * 订单超时未支付自动取消：
 * 订单状态条件更新（0 -> 2）→ 释放预扣库存 with_hold_quantity + 1 并写 RELEASE 流水
 * → 删除 miaosha_order 释放购买资格 → 回补 Redis 库存与已购标记。
 * 说明：未支付订单从未扣减 remain_quantity（成交口径），所以取消只需回补 with_hold_quantity。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderTimeoutTask {

    private final OrderInfoMapper orderInfoMapper;
    private final MiaoshaOrderMapper miaoshaOrderMapper;
    private final MiaoshaGoodsMapper miaoshaGoodsMapper;
    private final StockFlowMapper stockFlowMapper;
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
            MiaoshaGoods activity = miaoshaGoodsMapper.selectOne(new LambdaQueryWrapper<MiaoshaGoods>()
                    .eq(MiaoshaGoods::getGoodsId, goodsId));
            // 1) 回补 DB 预扣余量：with_hold_quantity + 1
            miaoshaGoodsMapper.releaseHold(goodsId);
            if (activity != null) {
                int beforeHold = activity.getWithHoldQuantity() == null ? 0 : activity.getWithHoldQuantity();
                int beforeRemain = activity.getRemainQuantity() == null ? 0 : activity.getRemainQuantity();
                // 2) 写 RELEASE 流水（幂等键 RELEASE:{orderId}）
                StockFlow flow = new StockFlow();
                flow.setBizType(StockFlow.BIZ_RELEASE);
                flow.setBizId(String.valueOf(order.getId()));
                flow.setActivityId(activity.getId());
                flow.setGoodsId(goodsId);
                flow.setUserId(userId);
                flow.setOrderId(order.getId());
                flow.setAction(StockFlow.ACTION_RELEASE);
                flow.setQuantity(1);
                flow.setBeforeHold(beforeHold);
                flow.setAfterHold(beforeHold + 1);
                flow.setBeforeRemain(beforeRemain);
                flow.setAfterRemain(beforeRemain);
                flow.setRemark("超时取消：with_hold_quantity +1，释放购买资格");
                stockFlowMapper.insert(flow);
            }
            // 3) 删除秒杀订单记录，释放“同一用户同一商品”唯一索引，允许用户重新抢购
            miaoshaOrderMapper.delete(new LambdaQueryWrapper<MiaoshaOrder>()
                    .eq(MiaoshaOrder::getOrderId, order.getId()));
            // 4) 回补 Redis 库存、移除已购标记、清理售罄标记与结果缓存
            redisTemplate.execute(luaScripts.getStockRestore(),
                    List.of(RedisKeys.stock(goodsId), RedisKeys.bought(goodsId)),
                    String.valueOf(userId), "1");
            soldOutCache.clear(goodsId);
            redisTemplate.delete(RedisKeys.result(userId, goodsId));
            log.info("订单超时取消 orderId={} userId={} goodsId={}（with_hold 已回补 +1）", order.getId(), userId, goodsId);
        }
    }
}
