package com.miaosha.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.miaosha.common.BusinessException;
import com.miaosha.common.ResultCode;
import com.miaosha.entity.Goods;
import com.miaosha.entity.OrderInfo;
import com.miaosha.mapper.GoodsMapper;
import com.miaosha.mapper.OrderInfoMapper;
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
     * 模拟支付：未支付 -> 已支付（幂等；超时已取消的订单拒绝支付）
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
            int updated = orderInfoMapper.payIfUnpaid(orderId, LocalDateTime.now());
            if (updated == 0) {
                OrderInfo latest = orderInfoMapper.selectById(orderId);
                if (latest != null && Integer.valueOf(OrderInfo.STATUS_CANCELLED).equals(latest.getStatus())) {
                    throw new BusinessException(ResultCode.ORDER_CANCELLED);
                }
            }
        }
        return getOrderDetail(userId, orderId);
    }
}
