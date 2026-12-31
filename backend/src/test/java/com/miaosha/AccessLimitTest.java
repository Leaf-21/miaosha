package com.miaosha;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.miaosha.common.ResultCode;
import com.miaosha.entity.Goods;
import com.miaosha.entity.MiaoshaGoods;
import com.miaosha.mapper.GoodsMapper;
import com.miaosha.mapper.MiaoshaGoodsMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 接口限流测试：开启 @AccessLimit 后，公开的验证码接口（IP 维度：20 次 / 5 秒）超出后返回 1109
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.miaosha.rate-limit-enabled=true",
                "app.init.enabled=false",
                "spring.kafka.consumer.group-id=miaosha-order-consumer-test-al",
                "app.miaosha.order-topic=miaosha-order-test-al-topic",
                "app.miaosha.order-dlt-topic=miaosha-order-test-al-dlt-topic",
                "app.miaosha.reconcile-interval-ms=3600000"
        })
@ActiveProfiles("test")
class AccessLimitTest {

    @Autowired
    private TestRestTemplate restTemplate;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private StringRedisTemplate redisTemplate;
    @Autowired
    private GoodsMapper goodsMapper;
    @Autowired
    private MiaoshaGoodsMapper miaoshaGoodsMapper;

    private Long goodsId;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM stock_flow");
        jdbcTemplate.update("DELETE FROM miaosha_order");
        jdbcTemplate.update("DELETE FROM order_info");
        jdbcTemplate.update("DELETE FROM miaosha_goods");
        jdbcTemplate.update("DELETE FROM goods");
        jdbcTemplate.update("DELETE FROM `user`");
        redisTemplate.execute((RedisCallback<Object>) connection -> {
            connection.serverCommands().flushDb();
            return null;
        });
        LocalDateTime now = LocalDateTime.now().withNano(0);
        Goods goods = new Goods();
        goods.setGoodsName("限流测试商品");
        goods.setGoodsPrice(new BigDecimal("10.00"));
        goods.setGoodsStock(10);
        goods.setCreateTime(now);
        goodsMapper.insert(goods);
        this.goodsId = goods.getId();

        MiaoshaGoods activity = new MiaoshaGoods();
        activity.setGoodsId(goodsId);
        activity.setMiaoshaPrice(new BigDecimal("1.00"));
        activity.setTotalStock(10);
        activity.setWithHoldQuantity(10);
        activity.setRemainQuantity(10);
        activity.setStartDate(now.minusHours(1));
        activity.setEndDate(now.plusHours(1));
        activity.setCreateTime(now);
        miaoshaGoodsMapper.insert(activity);
    }

    private JsonNode get(String path) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> resp = restTemplate.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
        return objectMapper.readTree(resp.getBody());
    }

    @Test
    @DisplayName("同一 IP 5 秒内超过 20 次验证码请求：第 21 次起返回 1109 限流")
    void captchaEndpoint_rateLimited() throws Exception {
        int ok = 0;
        int limited = 0;
        for (int i = 0; i < 25; i++) {
            JsonNode res = get("/api/miaosha/captcha?goodsId=" + goodsId);
            int code = res.get("code").asInt();
            if (code == 0) {
                ok++;
            } else if (code == ResultCode.ACCESS_LIMIT.getCode()) {
                limited++;
            }
        }
        assertEquals(20, ok, "前 20 次请求应放行");
        assertTrue(limited >= 5, "超出窗口配额的请求应被限流");
    }
}
