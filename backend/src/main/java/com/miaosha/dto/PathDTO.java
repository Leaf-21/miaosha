package com.miaosha.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class PathDTO {

    @NotNull(message = "商品ID不能为空")
    private Long goodsId;

    /** 验证码 ID（app.miaosha.captcha-enabled=true 时必填） */
    private String captchaId;

    /** 用户输入的验证码答案 */
    private String captchaCode;
}
