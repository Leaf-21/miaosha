package com.miaosha.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 秒杀活动（双字段库存模型）：
 * - withHoldQuantity：预扣库存余量。Redis 预扣 + DB 条件更新（reduceHold）维护，下单 -1、超时取消 +1；
 *   DB 侧防超卖的条件更新即为 WHERE with_hold_quantity > 0
 * - remainQuantity：实际剩余库存。支付成交时 -1，已支付订单取消/退款时回写 +1；恒有 withHold <= remain <= total
 */
@Data
@TableName("miaosha_goods")
public class MiaoshaGoods implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long goodsId;

    /** 秒杀价 */
    private BigDecimal miaoshaPrice;

    /** 活动总库存 */
    private Integer totalStock;

    /** 预扣库存余量（预扣口径） */
    private Integer withHoldQuantity;

    /** 实际剩余库存（成交口径） */
    private Integer remainQuantity;

    private LocalDateTime startDate;

    private LocalDateTime endDate;

    private LocalDateTime createTime;
}
