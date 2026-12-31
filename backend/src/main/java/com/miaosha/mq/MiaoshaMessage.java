package com.miaosha.mq;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 秒杀下单消息（Kafka 消息体，JSON 序列化）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MiaoshaMessage {

    private Long userId;

    private Long goodsId;

    private Long miaoshaGoodsId;

    /**
     * 预扣业务单号（幂等键）：在 doMiaosha 预扣成功时生成，随消息一起投递；
     * 同一消息因重试/重投被重复消费时保持不变，作为 stock_flow 的幂等键（biz_type=HOLD）
     */
    private String holdBizId;
}
