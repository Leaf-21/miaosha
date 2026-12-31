package com.miaosha.mq;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 秒杀下单消息（Redis List 元素，JSON 序列化）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MiaoshaMessage {

    private Long userId;

    private Long goodsId;

    private Long miaoshaGoodsId;
}
