package com.miaosha.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.miaosha.common.BusinessException;
import com.miaosha.common.ResultCode;
import com.miaosha.entity.Goods;
import com.miaosha.entity.MiaoshaGoods;
import com.miaosha.entity.OrderInfo;
import com.miaosha.entity.StockFlow;
import com.miaosha.mapper.GoodsMapper;
import com.miaosha.mapper.MiaoshaGoodsMapper;
import com.miaosha.mapper.OrderInfoMapper;
import com.miaosha.mapper.StockFlowMapper;
import com.miaosha.vo.OrderVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService {

    private final OrderInfoMapper orderInfoMapper;
    private final MiaoshaGoodsMapper miaoshaGoodsMapper;
    private final StockFlowMapper stockFlowMapper;
    private final GoodsMapper goodsMapper;

    public List<OrderVO> listOrders(Long userId) {
        List<OrderInfo> orders = orderInfoMapper.selectList(new LambdaQueryWrapper<OrderInfo>()
                .eq(OrderInfo::getUserId, userId)
                .orderByDesc(OrderInfo::getId));
        if (orders.isEmpty()) {
            return List.of();
        }
        Set<Long> goodsIds = orders.stream().map(OrderInfo::getGoodsId).collect(Collectors.toSet());
        Map<Long, Goods> goodsMap = goodsMapper.selectBatchIds(goodsIds).stream()
                .collect(Collectors.toMap(Goods::getId, g -> g));
        return orders.stream().map(o -> OrderVO.from(o, goodsMap.get(o.getGoodsId()))).toList();
    }

    public OrderVO getOrderDetail(Long userId, Long orderId) {
        OrderInfo order = orderInfoMapper.selectById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.ORDER_NOT_EXIST);
        }
        return OrderVO.from(order, goodsMapper.selectById(order.getGoodsId()));
    }

    /**
     * 模拟支付：订单状态用条件更新推进（待支付 -> 已支付，幂等），
     * 同时扣减实际剩余库存 remain_quantity 并写 PAY 流水（幂等键 = 订单ID）。
     */
    @Transactional(rollbackFor = Exception.class)
    public OrderVO payOrder(Long userId, Long orderId) {
        OrderInfo order = orderInfoMapper.selectById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.ORDER_NOT_EXIST);
        }
        if (Integer.valueOf(OrderInfo.STATUS_CANCELLED).equals(order.getStatus())) {
            throw new BusinessException(ResultCode.ORDER_CANCELLED);
        }
        if (Integer.valueOf(OrderInfo.STATUS_UNPAID).equals(order.getStatus())) {
            // 状态机条件更新：只有待支付订单能被推进为已支付
            int updated = orderInfoMapper.payIfUnpaid(orderId, LocalDateTime.now());
            if (updated == 0) {
                OrderInfo latest = orderInfoMapper.selectById(orderId);
                if (latest != null && Integer.valueOf(OrderInfo.STATUS_CANCELLED).equals(latest.getStatus())) {
                    throw new BusinessException(ResultCode.ORDER_CANCELLED);
                }
                return getOrderDetail(userId, orderId);
            }
            // 支付成交：实际剩余库存 remain_quantity 条件扣减 -1
            MiaoshaGoods activity = miaoshaGoodsMapper.selectOne(new LambdaQueryWrapper<MiaoshaGoods>()
                    .eq(MiaoshaGoods::getGoodsId, order.getGoodsId()));
            if (activity == null) {
                throw new BusinessException(ResultCode.GOODS_NOT_EXIST);
            }
            int beforeHold = activity.getWithHoldQuantity() == null ? 0 : activity.getWithHoldQuantity();
            int beforeRemain = activity.getRemainQuantity() == null ? 0 : activity.getRemainQuantity();
            int updatedRemain = miaoshaGoodsMapper.reduceRemain(order.getGoodsId());
            if (updatedRemain == 0) {
                throw new BusinessException(ResultCode.ORDER_STATUS_ERROR, "库存状态异常，无法完成支付");
            }
            // 流水 + 幂等键 PAY:{orderId}：同一订单只成交一次
            StockFlow flow = new StockFlow();
            flow.setBizType(StockFlow.BIZ_PAY);
            flow.setBizId(String.valueOf(orderId));
            flow.setActivityId(activity.getId());
            flow.setGoodsId(order.getGoodsId());
            flow.setUserId(userId);
            flow.setOrderId(orderId);
            flow.setAction(StockFlow.ACTION_PAY);
            flow.setQuantity(1);
            flow.setBeforeHold(beforeHold);
            flow.setAfterHold(beforeHold);
            flow.setBeforeRemain(beforeRemain);
            flow.setAfterRemain(beforeRemain - 1);
            flow.setRemark("支付成交：remain_quantity -1");
            stockFlowMapper.insert(flow);
            log.info("订单支付成功 orderId={} userId={} goodsId={} remain_quantity {} -> {}",
                    orderId, userId, order.getGoodsId(), beforeRemain, beforeRemain - 1);
        }
        return getOrderDetail(userId, orderId);
    }
}
