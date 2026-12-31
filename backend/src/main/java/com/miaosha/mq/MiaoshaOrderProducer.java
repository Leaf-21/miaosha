package com.miaosha.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.miaosha.common.BusinessException;
import com.miaosha.common.ResultCode;
import com.miaosha.config.AppProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * 秒杀下单消息生产者：预扣成功后同步发送一条 Kafka 消息（acks=all + 生产者幂等）。
 * 只有 Kafka 确认写入后才算“已受理”；发送失败抛异常，由调用方回补 Redis 预扣。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MiaoshaOrderProducer {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final AppProperties appProperties;
    private final ObjectMapper objectMapper;

    /** 消息 key = goodsId:userId，保证同一用户的消息进入同一分区（顺序处理，天然防并发重复） */
    public void sendOrderMessage(MiaoshaMessage message) {
        String key = message.getGoodsId() + ":" + message.getUserId();
        try {
            String payload = objectMapper.writeValueAsString(message);
            SendResult<String, String> result = kafkaTemplate
                    .send(appProperties.getMiaosha().getOrderTopic(), key, payload)
                    .get(5, TimeUnit.SECONDS);
            log.debug("秒杀下单消息已投递 topic={} partition={} offset={} key={}",
                    result.getRecordMetadata().topic(), result.getRecordMetadata().partition(),
                    result.getRecordMetadata().offset(), key);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.error("秒杀下单消息投递 Kafka 失败 key={}", key, e);
            throw new BusinessException(ResultCode.SERVER_ERROR, "下单消息投递失败，请稍后重试");
        }
    }
}
