package com.miaosha.util;

/**
 * Redis key 统一定义，避免散落在业务代码中的魔法字符串
 */
public final class RedisKeys {

    private RedisKeys() {
    }

    public static final String TOKEN_PREFIX = "miaosha:token:";
    public static final String CAPTCHA_PREFIX = "miaosha:captcha:";
    public static final String PATH_PREFIX = "miaosha:path:";
    public static final String STOCK_PREFIX = "miaosha:stock:";
    public static final String BOUGHT_PREFIX = "miaosha:bought:";
    public static final String RESULT_PREFIX = "miaosha:result:";
    public static final String RATE_LIMIT_PREFIX = "miaosha:rl:";

    public static final String CACHE_LIST = "miaosha:cache:miaosha-list";
    public static final String CACHE_DETAIL_PREFIX = "miaosha:cache:miaosha-detail:";
    public static final String CACHE_GOODS_LIST = "miaosha:cache:goods-list";
    public static final String CACHE_GOODS_DETAIL_PREFIX = "miaosha:cache:goods-detail:";

    public static String token(String token) {
        return TOKEN_PREFIX + token;
    }

    public static String captcha(String captchaId) {
        return CAPTCHA_PREFIX + captchaId;
    }

    public static String path(Long userId, Long goodsId) {
        return PATH_PREFIX + userId + ":" + goodsId;
    }

    public static String pathPattern(Long goodsId) {
        return PATH_PREFIX + "*:" + goodsId;
    }

    public static String stock(Long goodsId) {
        return STOCK_PREFIX + goodsId;
    }

    public static String bought(Long goodsId) {
        return BOUGHT_PREFIX + goodsId;
    }

    public static String result(Long userId, Long goodsId) {
        return RESULT_PREFIX + userId + ":" + goodsId;
    }

    public static String resultPattern(Long goodsId) {
        return RESULT_PREFIX + "*:" + goodsId;
    }

    public static String rateLimit(String subject, String uri) {
        return RATE_LIMIT_PREFIX + subject + ":" + uri;
    }

    public static String cacheDetail(Long goodsId) {
        return CACHE_DETAIL_PREFIX + goodsId;
    }

    public static String cacheGoodsDetail(Long goodsId) {
        return CACHE_GOODS_DETAIL_PREFIX + goodsId;
    }
}
