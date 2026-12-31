package com.miaosha.vo;

import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 秒杀商品展示对象（静态信息可缓存，status / remainSeconds / stockCount 每次请求实时刷新）
 */
@Data
public class MiaoshaGoodsVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 秒杀活动 ID */
    private Long id;

    private Long goodsId;

    private String goodsName;

    private String goodsTitle;

    private String goodsImg;

    private String goodsDetail;

    /** 原价 */
    private BigDecimal goodsPrice;

    /** 秒杀价 */
    private BigDecimal miaoshaPrice;

    /** 剩余库存 */
    private Integer stockCount;

    /** 活动总库存 */
    private Integer totalStock;

    /** 开始时间 yyyy-MM-dd HH:mm:ss */
    private String startDate;

    /** 结束时间 yyyy-MM-dd HH:mm:ss */
    private String endDate;

    /** 开始时间（毫秒时间戳，前端倒计时用） */
    private Long startTime;

    /** 结束时间（毫秒时间戳，前端倒计时用） */
    private Long endTime;

    /** 0-未开始 1-进行中 2-已结束（实时计算） */
    private Integer status;

    /** 距开始 / 距结束的秒数（实时计算） */
    private Long remainSeconds;
}
