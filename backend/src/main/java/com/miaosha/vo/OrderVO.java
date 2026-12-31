package com.miaosha.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.miaosha.entity.Goods;
import com.miaosha.entity.OrderInfo;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class OrderVO {

    private Long orderId;

    private Long goodsId;

    private String goodsName;

    private String goodsImg;

    private BigDecimal goodsPrice;

    private Integer goodsCount;

    /** 0-未支付 1-已支付 2-已取消 */
    private Integer status;

    private String statusDesc;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createDate;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime payDate;

    public static OrderVO from(OrderInfo order, Goods goods) {
        OrderVO vo = new OrderVO();
        vo.orderId = order.getId();
        vo.goodsId = order.getGoodsId();
        vo.goodsName = order.getGoodsName();
        vo.goodsImg = goods != null ? goods.getGoodsImg() : null;
        vo.goodsPrice = order.getGoodsPrice();
        vo.goodsCount = order.getGoodsCount();
        vo.status = order.getStatus();
        vo.statusDesc = switch (order.getStatus() == null ? -1 : order.getStatus()) {
            case OrderInfo.STATUS_UNPAID -> "未支付";
            case OrderInfo.STATUS_PAID -> "已支付";
            case OrderInfo.STATUS_CANCELLED -> "已取消";
            default -> "未知";
        };
        vo.createDate = order.getCreateDate();
        vo.payDate = order.getPayDate();
        return vo;
    }
}
