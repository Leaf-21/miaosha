package com.miaosha.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 秒杀排队结果：status 0-排队中 1-秒杀成功 2-秒杀失败
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MiaoshaResultVO {

    public static final int QUEUEING = 0;
    public static final int SUCCESS = 1;
    public static final int FAIL = 2;

    private Integer status;

    private Long orderId;

    private String reason;

    public static MiaoshaResultVO queueing() {
        return new MiaoshaResultVO(QUEUEING, null, null);
    }

    public static MiaoshaResultVO success(Long orderId) {
        return new MiaoshaResultVO(SUCCESS, orderId, null);
    }

    public static MiaoshaResultVO fail(String reason) {
        return new MiaoshaResultVO(FAIL, null, reason);
    }
}
