package com.miaosha.config;

import com.miaosha.interceptor.AccessLimitInterceptor;
import com.miaosha.interceptor.AuthInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class WebMvcConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;
    private final AccessLimitInterceptor accessLimitInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 1) 登录认证：除公开接口外，/api/** 全部需要登录
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/**")
                .excludePathPatterns(
                        "/api/auth/login",
                        "/api/auth/register",
                        "/api/goods/**",
                        "/api/miaosha/list",
                        "/api/miaosha/detail/**",
                        "/api/miaosha/captcha"
                );
        // 2) 接口限流：只对标注 @AccessLimit 的方法生效（需在认证之后执行，才能拿到当前用户）
        registry.addInterceptor(accessLimitInterceptor)
                .addPathPatterns("/api/**");
    }
}
