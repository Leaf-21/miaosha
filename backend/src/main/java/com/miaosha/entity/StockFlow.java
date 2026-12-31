package com.miaosha.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 库存流水：记录每次库存变动的业务单号、动作、变动数量与前后库存。
 * 唯一索引 (biz_type, biz_id) 作为业务幂等键：同一业务动作只生效一次。
 */
@Data
@TableName("stock_flow")
public class StockFlow implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 秒杀预扣（with_hold -1） */
    public static final String BIZ_HOLD = "HOLD";
    /** 超时取消释放预扣（with_hold +1） */
    public static final String BIZ_RELEASE = "RELEASE";
    /** 支付成交（remain -1） */
    public static final String BIZ_PAY = "PAY";
    /** 对账修复（Redis 库存以 DB 为准回写） */
    public static final String BIZ_REPAIR = "REPAIR";

    public static final String ACTION_DEDUCT = "DEDUCT";
    public static final String ACTION_RELEASE = "RELEASE";
    public static final String ACTION_PAY = "PAY";
    public static final String ACTION_REPAIR = "REPAIR";

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 业务类型：HOLD / RELEASE / PAY / REPAIR */
    private String bizType;

    /** 业务幂等键：HOLD=活动ID:商品ID:用户ID，RELEASE/PAY=订单ID，REPAIR=唯一编号 */
    private String bizId;

    private Long activityId;

    private Long goodsId;

    private Long userId;

    private Long orderId;

    /** 动作：DEDUCT / RELEASE / PAY / REPAIR */
    private String action;

    private Integer quantity;

    /** 变动前 with_hold_quantity（REPAIR 时为修复前 Redis 库存，-1 表示 key 缺失） */
    private Integer beforeHold;

    /** 变动后 with_hold_quantity（REPAIR 时为修复后写入 Redis 的库存） */
    private Integer afterHold;

    private Integer beforeRemain;

    private Integer afterRemain;

    private String remark;

    private LocalDateTime createTime;
}
