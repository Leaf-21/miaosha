package com.miaosha.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private Miaosha miaosha = new Miaosha();
    private Order order = new Order();
    private Cache cache = new Cache();
    private Init init = new Init();

    @Data
    public static class Miaosha {
        /** 是否启用图形验证码 */
        private boolean captchaEnabled = true;
        /** 是否启用接口限流 */
        private boolean rateLimitEnabled = true;
        /** Kafka 下单队列 topic */
        private String orderTopic = "miaosha-order-topic";
        /** Kafka 死信 topic（重试耗尽后转入） */
        private String orderDltTopic = "miaosha-order-dlt-topic";
        /** 消费者并发线程数（不大于 topic 分区数） */
        private int consumerThreads = 3;
        private int captchaTtlSeconds = 120;
        private int pathTtlSeconds = 60;
        private int resultTtlSeconds = 600;
        /** 定时对账间隔（毫秒） */
        private long reconcileIntervalMs = 300000;
    }

    @Data
    public static class Order {
        /** 未支付订单超时取消时间（分钟） */
        private int timeoutMinutes = 30;
        /** 超时订单扫描间隔（毫秒） */
        private long timeoutScanMillis = 60000;
    }

    @Data
    public static class Cache {
        /** 商品/秒杀列表缓存 TTL（秒） */
        private int ttlSeconds = 60;
    }

    @Data
    public static class Init {
        /** 空库时是否自动灌入演示数据 */
        private boolean enabled = true;
    }
}
