package com.miaosha.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("miaosha_goods")
public class MiaoshaGoods implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long goodsId;

    /** 秒杀价 */
    private BigDecimal miaoshaPrice;

    /** 剩余库存（DB 为准：下单成功扣减，取消订单回补） */
    private Integer stockCount;

    /** 活动总库存 */
    private Integer totalStock;

    private LocalDateTime startDate;

    private LocalDateTime endDate;

    private LocalDateTime createTime;
}
