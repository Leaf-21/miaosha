package com.miaosha.common;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Redis JSON 缓存与 SCAN 删除的小封装（底层统一使用 StringRedisTemplate + Jackson）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedisHelper {

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public <T> T getJson(String key, Class<T> clazz) {
        try {
            String json = redisTemplate.opsForValue().get(key);
            return json == null ? null : objectMapper.readValue(json, clazz);
        } catch (Exception e) {
            log.warn("读取 Redis JSON 失败 key={}: {}", key, e.getMessage());
            return null;
        }
    }

    public <T> T getJson(String key, TypeReference<T> type) {
        try {
            String json = redisTemplate.opsForValue().get(key);
            return json == null ? null : objectMapper.readValue(json, type);
        } catch (Exception e) {
            log.warn("读取 Redis JSON 失败 key={}: {}", key, e.getMessage());
            return null;
        }
    }

    public void setJson(String key, Object value, long ttlSeconds) {
        try {
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(value), Duration.ofSeconds(ttlSeconds));
        } catch (Exception e) {
            log.warn("写入 Redis JSON 失败 key={}: {}", key, e.getMessage());
        }
    }

    /**
     * 使用 SCAN 渐进删除匹配的 key（避免 KEYS 阻塞 Redis）
     */
    public long deleteByPattern(String pattern) {
        long deleted = 0;
        ScanOptions options = ScanOptions.scanOptions().match(pattern).count(200).build();
        List<String> batch = new ArrayList<>();
        try (Cursor<String> cursor = redisTemplate.scan(options)) {
            while (cursor.hasNext()) {
                batch.add(cursor.next());
                if (batch.size() >= 200) {
                    redisTemplate.delete(batch);
                    deleted += batch.size();
                    batch.clear();
                }
            }
        } catch (Exception e) {
            log.warn("SCAN 删除失败 pattern={}: {}", pattern, e.getMessage());
        }
        if (!batch.isEmpty()) {
            redisTemplate.delete(batch);
            deleted += batch.size();
        }
        return deleted;
    }
}
