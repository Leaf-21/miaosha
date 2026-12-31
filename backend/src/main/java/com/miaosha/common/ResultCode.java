package com.miaosha.common;

import lombok.Getter;

/**
 * 统一业务状态码：0 成功；4xx 通用错误；1xxx 用户/商品/秒杀业务错误；12xx 订单错误
 */
@Getter
public enum ResultCode {

    SUCCESS(0, "成功"),
    PARAM_ERROR(400, "请求参数错误"),
    UNAUTHORIZED(401, "未登录或登录已过期"),
    FORBIDDEN(403, "无权限访问"),
    NOT_FOUND(404, "资源不存在"),
    SERVER_ERROR(500, "系统繁忙，请稍后再试"),

    USERNAME_EXISTS(1001, "用户名已存在"),
    USERNAME_OR_PASSWORD_ERROR(1002, "用户名或密码错误"),

    GOODS_NOT_EXIST(1101, "商品不存在"),
    MIAOSHA_NOT_EXIST(1102, "秒杀活动不存在"),
    MIAOSHA_NOT_START(1103, "秒杀还未开始"),
    MIAOSHA_END(1104, "秒杀已经结束"),
    MIAOSHA_OVER(1105, "商品已售罄"),
    REPEAT_MIAOSHA(1106, "每人限购一件，不能重复秒杀"),
    CAPTCHA_ERROR(1107, "验证码错误或已过期"),
    PATH_INVALID(1108, "秒杀地址无效，请重新获取"),
    ACCESS_LIMIT(1109, "请求过于频繁，请稍后再试"),
    ACTIVITY_EXISTS(1110, "该商品已存在秒杀活动"),

    ORDER_NOT_EXIST(1201, "订单不存在"),
    ORDER_CANCELLED(1202, "订单已取消，无法支付"),
    ORDER_STATUS_ERROR(1203, "订单状态异常");

    private final int code;
    private final String message;

    ResultCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
