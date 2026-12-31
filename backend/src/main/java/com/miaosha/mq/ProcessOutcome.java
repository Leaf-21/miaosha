package com.miaosha.mq;

/**
 * 异步下单处理结果
 */
public enum ProcessOutcome {
    /** 下单成功 */
    SUCCESS,
    /** 数据库已存在该用户的订单（消息重复/并发），本次没有新建订单 */
    DUPLICATE,
    /** 数据库库存不足（售罄） */
    SOLD_OUT
}
