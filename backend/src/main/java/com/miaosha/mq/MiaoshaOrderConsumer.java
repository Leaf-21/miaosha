package com.miaosha.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.miaosha.service.MiaoshaService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * 秒杀下单消息消费者（Kafka，at-least-once）：
 * - 事务内完成：DB 条件扣减 with_hold_quantity → 写 stock_flow 幂等流水（唯一键）→ 建订单 / 秒杀订单
 * - 幂等：DB 已有订单直接返回成功；唯一索引冲突按已有订单纠正结果
 * - 失败：异常向上抛出 → DefaultErrorHandler 重试（500ms × 3）→ 仍失败转死信 DLT 并写失败结果；
 *   Redis 预扣不回补（宁可少卖，不可超卖），由周期对账发现差异后 repair 恢复
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MiaoshaOrderConsumer {

    private final MiaoshaService miaoshaService;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "${app.miaosha.order-topic}", concurrency = "${app.miaosha.consumer-threads:3}")
    public void onOrderMessage(ConsumerRecord<String, String> record) {
        MiaoshaMessage message;
        try {
            message = objectMapper.readValue(record.value(), MiaoshaMessage.class);
        } catch (Exception e) {
            log.error("无法解析秒杀消息，直接跳过 topic={} partition={} offset={} value={}",
                    record.topic(), record.partition(), record.offset(), record.value());
            return;
        }
        try {
            OrderProcessResult result = miaoshaService.processOrder(message);
            switch (result.outcome()) {
                case SUCCESS, DUPLICATE ->
                        miaoshaService.setResultSuccess(message.getUserId(), message.getGoodsId(), result.orderId());
                case SOLD_OUT -> miaoshaService.handleSoldOut(message.getUserId(), message.getGoodsId());
                default -> {
                }
            }
        } catch (DataIntegrityViolationException e) {
            // stock_flow.uk_biz 或 miaosha_order.uk_user_goods 冲突：事务已回滚，按幂等规则处理，不重复扣库存
            log.warn("秒杀下单唯一索引冲突 userId={} goodsId={}: {}",
                    message.getUserId(), message.getGoodsId(), e.getMessage());
            OrderProcessResult existing = miaoshaService.findExistingOrder(message.getUserId(), message.getGoodsId());
            if (existing.outcome() == ProcessOutcome.DUPLICATE) {
                miaoshaService.setResultSuccess(message.getUserId(), message.getGoodsId(), existing.orderId());
            } else {
                miaoshaService.setResultFail(message.getUserId(), message.getGoodsId(), "系统繁忙，请稍后重试");
            }
        }
        // 其余异常不在此捕获：交给 Kafka 容器 ErrorHandler 重试，重试耗尽转死信并写失败结果
    }
}
