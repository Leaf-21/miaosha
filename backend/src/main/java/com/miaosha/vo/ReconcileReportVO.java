package com.miaosha.vo;

import lombok.Data;

import java.io.Serializable;

/**
 * 库存对账报告（单商品）：Redis 预扣库存 ↔ DB with_hold_quantity / remain_quantity ↔ 订单 / 流水
 */
@Data
public class ReconcileReportVO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long activityId;

    private Long goodsId;

    private String goodsName;

    /** 活动总库存 */
    private Integer totalStock;

    /** DB 预扣库存余量 with_hold_quantity（对账基准） */
    private Integer dbWithHold;

    /** DB 实际剩余库存 remain_quantity（成交口径） */
    private Integer dbRemain;

    /** Redis 当前库存（key 缺失时为 null） */
    private Integer redisAvailable;

    /** Redis 库存 key 是否存在 */
    private boolean redisKeyExists;

    /** 差异 = redisAvailable - dbWithHold（null 表示 Redis key 缺失） */
    private Integer diff;

    /** 对账前是否完全一致（Redis 匹配 + 不变量成立） */
    private boolean consistent;

    /** 不变量 with_hold_quantity <= remain_quantity <= total_stock 是否成立 */
    private boolean stockInvariant;

    /** 预扣不变量：total_stock - with_hold_quantity == COUNT(miaosha_order) */
    private boolean holdInvariant;

    /** 成交流水不变量：total_stock - remain_quantity == COUNT(已支付订单) */
    private boolean payInvariant;

    /** 本次是否执行了 repair（以 DB 为准回写 Redis） */
    private boolean repaired;

    /** repair 后写入 Redis 的库存值 */
    private Integer repairedTo;

    /** REPAIR 流水幂等键（repair 时生成） */
    private String repairBizId;

    /** 对账后最终是否一致（repair 后 Redis == DB with_hold_quantity 且不变量成立） */
    private boolean finalConsistent;

    /** 人类可读说明 */
    private String message;
}
