package com.miaosha.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.miaosha.mq.MiaoshaMessage;
import com.miaosha.service.MiaoshaService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Kafka 配置：
 * - 声明下单 topic（3 分区）与死信 topic（DLT），由 KafkaAdmin 自动创建
 * - 消费异常处理：本地重试 3 次（间隔 500ms），仍失败则转投 DLT 并把秒杀结果写成失败
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class KafkaConfig {

    private final AppProperties appProperties;

    @Bean
    public NewTopic miaoshaOrderTopic() {
        return TopicBuilder.name(appProperties.getMiaosha().getOrderTopic())
                .partitions(3)
                .replicas(1)
                .build();
    }

    @Bean
    public NewTopic miaoshaOrderDltTopic() {
        return TopicBuilder.name(appProperties.getMiaosha().getOrderDltTopic())
                .partitions(1)
                .replicas(1)
                .build();
    }

    @Bean
    public CommonErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafkaTemplate,
                                                MiaoshaService miaoshaService,
                                                ObjectMapper objectMapper) {
        DeadLetterPublishingRecoverer dltRecoverer = new DeadLetterPublishingRecoverer(kafkaTemplate,
                (record, ex) -> new TopicPartition(appProperties.getMiaosha().getOrderDltTopic(), -1));
        ConsumerRecordRecoverer recoverer = (record, ex) -> {
            log.error("秒杀下单消息重试耗尽，转入死信 topic={} partition={} offset={} key={}",
                    record.topic(), record.partition(), record.offset(), record.key(), ex);
            dltRecoverer.accept(record, ex);
            try {
                MiaoshaMessage msg = objectMapper.readValue(String.valueOf(record.value()), MiaoshaMessage.class);
                miaoshaService.setResultFail(msg.getUserId(), msg.getGoodsId(), "系统繁忙，请稍后重试");
            } catch (Exception e) {
                log.warn("写入死信失败结果失败: {}", e.getMessage());
            }
        };
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, new FixedBackOff(500L, 3L));
        handler.setCommitRecovered(true);
        return handler;
    }
}
