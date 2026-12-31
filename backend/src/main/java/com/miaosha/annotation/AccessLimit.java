package com.miaosha.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 接口限流注解：在 seconds 秒窗口内最多允许 maxCount 次请求（Redis 固定窗口计数）
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface AccessLimit {

    int seconds() default 5;

    int maxCount() default 10;

    boolean needLogin() default true;
}
