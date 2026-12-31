package com.miaosha.interceptor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.miaosha.common.Result;
import com.miaosha.common.ResultCode;
import com.miaosha.common.UserContext;
import com.miaosha.entity.User;
import com.miaosha.util.RedisKeys;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.time.Duration;

/**
 * 登录认证拦截器：
 * 1. 解析 Authorization: Bearer {token}（兼容 header "token"）→ Redis 取用户，滑动续期 30 分钟
 * 2. 未登录返回 code=401；/api/admin/** 额外校验管理员角色（role=1）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String token = resolveToken(request);
        User user = null;
        if (StringUtils.hasText(token)) {
            String json = redisTemplate.opsForValue().get(RedisKeys.token(token));
            if (json != null) {
                try {
                    user = objectMapper.readValue(json, User.class);
                    // 滑动续期
                    redisTemplate.expire(RedisKeys.token(token), Duration.ofMinutes(30));
                } catch (Exception e) {
                    log.warn("解析 token 对应用户失败: {}", e.getMessage());
                }
            }
        }
        if (user == null) {
            writeJson(response, Result.fail(ResultCode.UNAUTHORIZED));
            return false;
        }
        UserContext.set(user);
        if (request.getRequestURI().startsWith("/api/admin/")
                && !Integer.valueOf(User.ROLE_ADMIN).equals(user.getRole())) {
            writeJson(response, Result.fail(ResultCode.FORBIDDEN));
            return false;
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        UserContext.clear();
    }

    public static String resolveToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (StringUtils.hasText(auth)) {
            return auth.startsWith("Bearer ") ? auth.substring(7).trim() : auth.trim();
        }
        String token = request.getHeader("token");
        if (StringUtils.hasText(token)) {
            return token.trim();
        }
        return request.getParameter("token");
    }

    private void writeJson(HttpServletResponse response, Result<?> result) throws IOException {
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(result));
    }
}
