package com.miaosha.dto;

import lombok.Data;

@Data
public class ReconcileDTO {

    /** 指定商品 ID；为空表示对全部秒杀活动对账 */
    private Long goodsId;
}
