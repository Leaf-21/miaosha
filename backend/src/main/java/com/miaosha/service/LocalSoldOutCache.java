package com.miaosha.service;

import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 本地内存售罄标记：商品售罄后在 JVM 内直接短路请求，减少 Redis 访问。
 * 思路参考 qiurunze123/miaosha 的 localOverMap，这里用并发安全的 ConcurrentHashMap 并在重置/回补时清理。
 */
@Component
public class LocalSoldOutCache {

    private final ConcurrentHashMap<Long, Boolean> soldOutMap = new ConcurrentHashMap<>();

    public boolean isSoldOut(Long goodsId) {
        return Boolean.TRUE.equals(soldOutMap.get(goodsId));
    }

    public void markSoldOut(Long goodsId) {
        soldOutMap.put(goodsId, Boolean.TRUE);
    }

    public void clear(Long goodsId) {
        soldOutMap.remove(goodsId);
    }

    public void clearAll() {
        soldOutMap.clear();
    }
}
