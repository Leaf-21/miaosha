package com.miaosha.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * Redis Lua 脚本集中管理（避免多个 DefaultRedisScript Bean 注入歧义）
 */
@Configuration
public class LuaScripts {

    private final DefaultRedisScript<Long> stockDeduct = load("lua/stock_deduct.lua");
    private final DefaultRedisScript<Long> stockRestore = load("lua/stock_restore.lua");
    private final DefaultRedisScript<Long> rateLimit = load("lua/rate_limit.lua");

    private static DefaultRedisScript<Long> load(String path) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(path));
        script.setResultType(Long.class);
        return script;
    }

    public DefaultRedisScript<Long> getStockDeduct() {
        return stockDeduct;
    }

    public DefaultRedisScript<Long> getStockRestore() {
        return stockRestore;
    }

    public DefaultRedisScript<Long> getRateLimit() {
        return rateLimit;
    }
}
