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
        /** 异步下单队列 key（Redis List） */
        private String queueKey = "miaosha:queue";
        /** 消费者线程数 */
        private int consumerThreads = 4;
        private int captchaTtlSeconds = 120;
        private int pathTtlSeconds = 60;
        private int resultTtlSeconds = 600;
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
