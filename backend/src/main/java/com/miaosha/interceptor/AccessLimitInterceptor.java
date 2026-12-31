package com.miaosha.interceptor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.miaosha.annotation.AccessLimit;
import com.miaosha.common.Result;
import com.miaosha.common.ResultCode;
import com.miaosha.common.UserContext;
import com.miaosha.config.AppProperties;
import com.miaosha.config.LuaScripts;
import com.miaosha.entity.User;
import com.miaosha.util.RedisKeys;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.util.List;

/**
 * 接口限流拦截器：读取控制器方法上的 @AccessLimit，基于 Redis 固定窗口计数（Lua 原子实现）。
 * 已登录用户按 userId 限流，未登录（公开接口）按 IP 限流。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AccessLimitInterceptor implements HandlerInterceptor {

    private final StringRedisTemplate redisTemplate;
    private final LuaScripts luaScripts;
    private final ObjectMapper objectMapper;
    private final AppProperties appProperties;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }
        AccessLimit limit = handlerMethod.getMethodAnnotation(AccessLimit.class);
        if (limit == null || !appProperties.getMiaosha().isRateLimitEnabled()) {
            return true;
        }
        User user = UserContext.get();
        if (limit.needLogin() && user == null) {
            writeJson(response, Result.fail(ResultCode.UNAUTHORIZED));
            return false;
        }
        String subject = user != null ? "u" + user.getId() : "ip" + clientIp(request);
        String key = RedisKeys.rateLimit(subject, request.getRequestURI());
        Long allowed = redisTemplate.execute(luaScripts.getRateLimit(), List.of(key),
                String.valueOf(limit.seconds()), String.valueOf(limit.maxCount()));
        if (allowed == null || allowed == 0L) {
            writeJson(response, Result.fail(ResultCode.ACCESS_LIMIT));
            return false;
        }
        return true;
    }

    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    private void writeJson(HttpServletResponse response, Result<?> result) throws IOException {
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(result));
    }
}
