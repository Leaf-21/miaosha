package com.miaosha;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.miaosha.common.BusinessException;
import com.miaosha.common.ResultCode;
import com.miaosha.dto.PathDTO;
import com.miaosha.entity.Goods;
import com.miaosha.entity.MiaoshaGoods;
import com.miaosha.entity.MiaoshaOrder;
import com.miaosha.entity.OrderInfo;
import com.miaosha.entity.StockFlow;
import com.miaosha.entity.User;
import com.miaosha.mapper.GoodsMapper;
import com.miaosha.mapper.MiaoshaGoodsMapper;
import com.miaosha.mapper.MiaoshaOrderMapper;
import com.miaosha.mapper.OrderInfoMapper;
import com.miaosha.mapper.StockFlowMapper;
import com.miaosha.mapper.UserMapper;
import com.miaosha.service.MiaoshaService;
import com.miaosha.service.ReconcileService;
import com.miaosha.task.OrderTimeoutTask;
import com.miaosha.util.PasswordUtil;
import com.miaosha.util.RedisKeys;
import com.miaosha.vo.CaptchaVO;
import com.miaosha.vo.MiaoshaResultVO;
import com.miaosha.vo.ReconcileReportVO;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 秒杀系统集成测试（连接本机项目专用 MySQL 3307 的 miaosha_test 库 + Redis db 1 + 独立 Kafka topic）
 * 覆盖：完整 HTTP 流程、并发防超卖/防重复、stock_flow 流水幂等、同一用户只下一单、
 * 支付扣减 remain、超时取消释放 with_hold、Redis key 丢失自愈、对账差异报告与 repair
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class MiaoshaIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private StringRedisTemplate redisTemplate;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private GoodsMapper goodsMapper;
    @Autowired
    private MiaoshaGoodsMapper miaoshaGoodsMapper;
    @Autowired
    private OrderInfoMapper orderInfoMapper;
    @Autowired
    private MiaoshaOrderMapper miaoshaOrderMapper;
    @Autowired
    private StockFlowMapper stockFlowMapper;
    @Autowired
    private MiaoshaService miaoshaService;
    @Autowired
    private ReconcileService reconcileService;
    @Autowired
    private OrderTimeoutTask orderTimeoutTask;

    private Long goodsId;
    private Long activityId;

    // ==================== 测试数据准备 ====================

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
    }

    /** 创建 1 个商品 + 1 个进行中活动（双字段库存均为 stock），并预热 Redis 库存与缓存 */
    private void seedActivity(int stock) {
        LocalDateTime now = LocalDateTime.now().withNano(0);
        Goods goods = new Goods();
        goods.setGoodsName("测试商品");
        goods.setGoodsTitle("集成测试用商品");
        goods.setGoodsImg("/img/goods-1.svg");
        goods.setGoodsDetail("测试详情");
        goods.setGoodsPrice(new BigDecimal("100.00"));
        goods.setGoodsStock(stock);
        goods.setCreateTime(now);
        goodsMapper.insert(goods);
        this.goodsId = goods.getId();

        MiaoshaGoods activity = new MiaoshaGoods();
        activity.setGoodsId(goodsId);
        activity.setMiaoshaPrice(new BigDecimal("9.90"));
        activity.setTotalStock(stock);
        activity.setWithHoldQuantity(stock);
        activity.setRemainQuantity(stock);
        activity.setStartDate(now.minusHours(1));
        activity.setEndDate(now.plusDays(1));
        activity.setCreateTime(now);
        miaoshaGoodsMapper.insert(activity);
        this.activityId = activity.getId();

        miaoshaService.warmUp();
    }

    private User createUser(String username, int role) {
        User user = new User();
        user.setUsername(username);
        String salt = PasswordUtil.newSalt();
        user.setSalt(salt);
        user.setPassword(PasswordUtil.hash("123456", salt));
        user.setNickname(username);
        user.setRole(role);
        user.setCreateTime(LocalDateTime.now());
        userMapper.insert(user);
        return user;
    }

    /** 走完整验证码流程为用户签发隐藏 path */
    private String issuePath(Long userId, Long goodsId) {
        CaptchaVO captcha = miaoshaService.getCaptcha(goodsId);
        String answer = redisTemplate.opsForValue().get(RedisKeys.captcha(captcha.getCaptchaId()));
        PathDTO dto = new PathDTO();
        dto.setGoodsId(goodsId);
        dto.setCaptchaId(captcha.getCaptchaId());
        dto.setCaptchaCode(answer);
        return miaoshaService.getMiaoshaPath(userId, dto);
    }

    /** 等待 Kafka 消费者把订单落库 */
    private void awaitOrders(int expected, long timeoutMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            Long count = miaoshaOrderMapper.selectCount(null);
            if (count != null && count >= expected) {
                return;
            }
            Thread.sleep(50);
        }
    }

    private int flowCount(String bizType) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM stock_flow WHERE biz_type = ?", Integer.class, bizType);
        return count == null ? 0 : count;
    }

    private int flowDistinctBizId(String bizType) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT biz_id) FROM stock_flow WHERE biz_type = ?", Integer.class, bizType);
        return count == null ? 0 : count;
    }

    private MiaoshaGoods activity() {
        return miaoshaGoodsMapper.selectById(activityId);
    }

    // ==================== HTTP 完整链路 ====================

    private JsonNode call(HttpMethod method, String path, Object body, String token) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        String jsonBody = body == null ? null : (body instanceof String s ? s : objectMapper.writeValueAsString(body));
        ResponseEntity<String> response = restTemplate.exchange(path, HttpMethod.valueOf(method.name()),
                new HttpEntity<>(jsonBody, headers), String.class);
        return objectMapper.readTree(response.getBody());
    }

    @Test
    @DisplayName("完整 HTTP 流程：注册→验证码→隐藏path→秒杀（Kafka 异步）→轮询→支付扣 remain→重复秒杀被拒→对账一致")
    void fullHttpFlow() throws Exception {
        seedActivity(5);
        // 注册（自动登录）
        JsonNode reg = call(HttpMethod.POST, "/api/auth/register",
                Map.of("username", "alice", "password", "123456", "nickname", "Alice"), null);
        assertEquals(0, reg.get("code").asInt(), "注册应成功");
        String token = reg.get("data").get("token").asText();
        assertFalse(token.isBlank());

        // 未登录访问受保护接口 -> 401；普通用户访问管理端 -> 403
        JsonNode unauth = call(HttpMethod.POST, "/api/miaosha/path", Map.of("goodsId", goodsId), null);
        assertEquals(ResultCode.UNAUTHORIZED.getCode(), unauth.get("code").asInt());
        JsonNode forbidden = call(HttpMethod.GET, "/api/admin/miaosha/list", null, token);
        assertEquals(ResultCode.FORBIDDEN.getCode(), forbidden.get("code").asInt());

        // 错误验证码 -> 1107，且验证码一次性失效
        JsonNode captcha1 = call(HttpMethod.GET, "/api/miaosha/captcha?goodsId=" + goodsId, null, null);
        String captchaId1 = captcha1.get("data").get("captchaId").asText();
        String answer1 = redisTemplate.opsForValue().get(RedisKeys.captcha(captchaId1));
        JsonNode wrongCaptcha = call(HttpMethod.POST, "/api/miaosha/path",
                Map.of("goodsId", goodsId, "captchaId", captchaId1, "captchaCode", "999"), token);
        assertEquals(ResultCode.CAPTCHA_ERROR.getCode(), wrongCaptcha.get("code").asInt());
        JsonNode reuseCaptcha = call(HttpMethod.POST, "/api/miaosha/path",
                Map.of("goodsId", goodsId, "captchaId", captchaId1, "captchaCode", answer1), token);
        assertEquals(ResultCode.CAPTCHA_ERROR.getCode(), reuseCaptcha.get("code").asInt(), "验证码使用一次后必须失效");

        // 正确验证码换 path
        JsonNode captcha2 = call(HttpMethod.GET, "/api/miaosha/captcha?goodsId=" + goodsId, null, null);
        String captchaId2 = captcha2.get("data").get("captchaId").asText();
        String answer2 = redisTemplate.opsForValue().get(RedisKeys.captcha(captchaId2));
        JsonNode pathRes = call(HttpMethod.POST, "/api/miaosha/path",
                Map.of("goodsId", goodsId, "captchaId", captchaId2, "captchaCode", answer2), token);
        assertEquals(0, pathRes.get("code").asInt(), "正确验证码应返回 path: " + pathRes);
        String path = pathRes.get("data").asText();

        // 伪造 path -> 1108
        JsonNode badPath = call(HttpMethod.POST, "/api/miaosha/deadbeef/do_miaosha", Map.of("goodsId", goodsId), token);
        assertEquals(ResultCode.PATH_INVALID.getCode(), badPath.get("code").asInt());

        // 正常秒杀 -> 立即返回“已受理”（排队中），DB 尚未落库
        JsonNode doRes = call(HttpMethod.POST, "/api/miaosha/" + path + "/do_miaosha", Map.of("goodsId", goodsId), token);
        assertEquals(0, doRes.get("code").asInt(), "秒杀应进入排队: " + doRes);

        // 轮询结果直到成功
        Long orderId = null;
        long deadline = System.currentTimeMillis() + 8000;
        while (System.currentTimeMillis() < deadline) {
            JsonNode result = call(HttpMethod.GET, "/api/miaosha/result?goodsId=" + goodsId, null, token);
            int status = result.get("data").get("status").asInt();
            if (status == 1) {
                orderId = result.get("data").get("orderId").asLong();
                break;
            }
            assertTrue(status != 2, "秒杀结果不应失败: " + result);
            Thread.sleep(50);
        }
        assertNotNull(orderId, "Kafka 消费后应写入成功结果");

        // 双字段库存（未支付）：with_hold -1，remain 不变；HOLD 流水 1 条
        assertEquals(4, activity().getWithHoldQuantity().intValue(), "with_hold_quantity 应扣减 1");
        assertEquals(5, activity().getRemainQuantity().intValue(), "未支付时 remain_quantity 不变");
        assertEquals(1, flowCount(StockFlow.BIZ_HOLD), "应有一条 HOLD 流水");
        Map<String, Object> holdFlow = jdbcTemplate.queryForMap(
                "SELECT biz_id, before_hold, after_hold FROM stock_flow WHERE biz_type = 'HOLD'");
        assertEquals(5, ((Number) holdFlow.get("before_hold")).intValue());
        assertEquals(4, ((Number) holdFlow.get("after_hold")).intValue());
        assertTrue(String.valueOf(holdFlow.get("biz_id")).startsWith("H"), "HOLD biz_id 应为预扣单号");

        // 重复秒杀 -> 1106
        JsonNode repeat = call(HttpMethod.POST, "/api/miaosha/" + path + "/do_miaosha", Map.of("goodsId", goodsId), token);
        assertEquals(ResultCode.REPEAT_MIAOSHA.getCode(), repeat.get("code").asInt());

        // 订单列表 & 支付
        JsonNode orders = call(HttpMethod.GET, "/api/order/list", null, token);
        assertEquals(1, orders.get("data").size());
        assertEquals(orderId.longValue(), orders.get("data").get(0).get("orderId").asLong());
        assertEquals(0, orders.get("data").get(0).get("status").asInt());

        JsonNode pay = call(HttpMethod.POST, "/api/order/pay", Map.of("orderId", orderId), token);
        assertEquals(0, pay.get("code").asInt());
        assertEquals(1, pay.get("data").get("status").asInt());
        assertEquals("已支付", pay.get("data").get("statusDesc").asText());

        // 支付成交：remain_quantity -1，with_hold 不变；PAY 流水 1 条（幂等键=订单ID）
        assertEquals(4, activity().getWithHoldQuantity().intValue());
        assertEquals(4, activity().getRemainQuantity().intValue(), "支付后 remain_quantity 应扣减 1");
        assertEquals(1, flowCount(StockFlow.BIZ_PAY), "应有一条 PAY 流水");
        Map<String, Object> payFlow = jdbcTemplate.queryForMap(
                "SELECT biz_id, before_remain, after_remain FROM stock_flow WHERE biz_type = 'PAY'");
        assertEquals(String.valueOf(orderId), String.valueOf(payFlow.get("biz_id")));
        assertEquals(5, ((Number) payFlow.get("before_remain")).intValue());
        assertEquals(4, ((Number) payFlow.get("after_remain")).intValue());

        // 幂等支付：不重复扣 remain、不重复写流水
        JsonNode payAgain = call(HttpMethod.POST, "/api/order/pay", Map.of("orderId", orderId), token);
        assertEquals(0, payAgain.get("code").asInt());
        assertEquals(1, payAgain.get("data").get("status").asInt());
        assertEquals(4, activity().getRemainQuantity().intValue());
        assertEquals(1, flowCount(StockFlow.BIZ_PAY));

        // DB / Redis 库存一致：with_hold 4 == Redis 4
        assertEquals("4", redisTemplate.opsForValue().get(RedisKeys.stock(goodsId)));

        // 管理端手动对账接口：一致，无需修复
        createUser("admin1", User.ROLE_ADMIN);
        JsonNode adminLogin = call(HttpMethod.POST, "/api/auth/login",
                Map.of("username", "admin1", "password", "123456"), null);
        String adminToken = adminLogin.get("data").get("token").asText();
        JsonNode reconcileRes = call(HttpMethod.POST, "/api/admin/reconcile",
                Map.of("goodsId", goodsId), adminToken);
        assertEquals(0, reconcileRes.get("code").asInt());
        JsonNode report0 = reconcileRes.get("data").get(0);
        assertTrue(report0.get("consistent").asBoolean(), "对账应一致: " + report0);
        assertTrue(report0.get("finalConsistent").asBoolean());
        assertFalse(report0.get("repaired").asBoolean());
        assertTrue(report0.get("holdInvariant").asBoolean());
        assertTrue(report0.get("payInvariant").asBoolean());
    }

    // ==================== 并发核心：防超卖 / 防重复 / 流水幂等 ====================

    @Test
    @DisplayName("200 用户并发抢 50 库存：恰好 50 单、流水无重复幂等记录、不超卖、库存归零")
    void concurrentMiaosha_noOversell_noDuplicateOrders() throws Exception {
        int stock = 50;
        int users = 200;
        seedActivity(stock);
        Long targetGoodsId = goodsId;
        Long targetActivityId = activityId;

        List<Long> userIds = new ArrayList<>();
        Map<Long, String> paths = new HashMap<>();
        for (int i = 0; i < users; i++) {
            User user = createUser("u" + i, User.ROLE_USER);
            userIds.add(user.getId());
            paths.put(user.getId(), issuePath(user.getId(), targetGoodsId));
        }

        ExecutorService pool = Executors.newFixedThreadPool(users);
        CountDownLatch ready = new CountDownLatch(users);
        CountDownLatch go = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(users);
        AtomicInteger enqueued = new AtomicInteger();
        AtomicInteger soldOut = new AtomicInteger();
        AtomicInteger other = new AtomicInteger();

        for (Long userId : userIds) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                    miaoshaService.doMiaosha(userId, paths.get(userId), targetGoodsId);
                    enqueued.incrementAndGet();
                } catch (BusinessException e) {
                    if (e.getCode() == ResultCode.MIAOSHA_OVER.getCode()) {
                        soldOut.incrementAndGet();
                    } else {
                        other.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        assertTrue(ready.await(15, TimeUnit.SECONDS), "线程应全部就绪");
        go.countDown();
        assertTrue(done.await(60, TimeUnit.SECONDS), "并发秒杀应在 60 秒内完成");
        pool.shutdown();

        // Redis 预扣阶段：只有 stock 个用户进入 Kafka 排队，其余全部售罄
        assertEquals(stock, enqueued.get(), "应恰好有 stock 个请求通过 Redis 预扣");
        assertEquals(users - stock, soldOut.get(), "其余请求应返回已售罄");
        assertEquals(0, other.get(), "不应出现其他异常");

        // 等待 Kafka 消费者把订单落库
        awaitOrders(stock, 30000);
        Thread.sleep(500);
        assertEquals(stock, miaoshaOrderMapper.selectCount(null).intValue(), "DB 秒杀订单数应等于库存");
        assertEquals(stock, orderInfoMapper.selectCount(null).intValue(), "DB 订单数应等于库存");

        // 不超卖、不重复：每用户最多 1 单，订单号唯一
        List<MiaoshaOrder> orders = miaoshaOrderMapper.selectList(null);
        Set<Long> distinctUsers = new HashSet<>();
        Set<Long> distinctOrderIds = new HashSet<>();
        for (MiaoshaOrder o : orders) {
            distinctUsers.add(o.getUserId());
            distinctOrderIds.add(o.getOrderId());
        }
        assertEquals(stock, distinctUsers.size(), "同一用户不能出现在多个订单中");
        assertEquals(stock, distinctOrderIds.size(), "订单号必须唯一");

        // 流水表无重复幂等记录：HOLD 流水数 == 50，biz_id 去重 == 50，uk_biz 保证唯一
        assertEquals(stock, flowCount(StockFlow.BIZ_HOLD), "HOLD 流水数应等于库存");
        assertEquals(stock, flowDistinctBizId(StockFlow.BIZ_HOLD), "HOLD 流水幂等键不能重复");
        Integer dupHold = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM (SELECT biz_id FROM stock_flow WHERE biz_type='HOLD' GROUP BY biz_id HAVING COUNT(*) > 1) t",
                Integer.class);
        assertEquals(0, dupHold == null ? 0 : dupHold.intValue(), "不允许出现重复的幂等流水");

        // 双字段库存：未支付场景 with_hold 归零、remain 保持总库存
        MiaoshaGoods after = miaoshaGoodsMapper.selectById(targetActivityId);
        assertEquals(0, after.getWithHoldQuantity().intValue(), "DB with_hold_quantity 应归零");
        assertEquals(stock, after.getRemainQuantity().intValue(), "未支付时 remain_quantity 不变");
        assertEquals("0", redisTemplate.opsForValue().get(RedisKeys.stock(targetGoodsId)), "Redis 库存应归零");

        // 成功结果的用户数 == stock，与订单一一对应
        int successResults = 0;
        for (MiaoshaOrder o : orders) {
            MiaoshaResultVO r = miaoshaService.getMiaoshaResult(o.getUserId(), targetGoodsId);
            if (r.getStatus() == MiaoshaResultVO.SUCCESS && o.getOrderId().equals(r.getOrderId())) {
                successResults++;
            }
        }
        assertEquals(stock, successResults, "成功结果数应等于订单数");

        // 收尾对账：全部一致
        List<ReconcileReportVO> reports = reconcileService.reconcile(targetGoodsId, false);
        assertEquals(1, reports.size());
        assertTrue(reports.get(0).isConsistent(), "压测后对账应一致: " + reports.get(0).getMessage());
    }

    // ==================== 同一用户并发只下一单 ====================

    @Test
    @DisplayName("同一用户 30 线程并发请求：只成功 1 单，其余返回重复秒杀，流水只留 1 条")
    void sameUserConcurrent_onlyOneOrder() throws Exception {
        seedActivity(10);
        Long targetGoodsId = goodsId;
        User user = createUser("solo", User.ROLE_USER);
        String path = issuePath(user.getId(), targetGoodsId);

        int threads = 30;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger enqueued = new AtomicInteger();
        AtomicInteger repeat = new AtomicInteger();
        AtomicInteger other = new AtomicInteger();

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                    miaoshaService.doMiaosha(user.getId(), path, targetGoodsId);
                    enqueued.incrementAndGet();
                } catch (BusinessException e) {
                    if (e.getCode() == ResultCode.REPEAT_MIAOSHA.getCode()) {
                        repeat.incrementAndGet();
                    } else {
                        other.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        ready.await(10, TimeUnit.SECONDS);
        go.countDown();
        assertTrue(done.await(30, TimeUnit.SECONDS));
        pool.shutdown();

        assertEquals(1, enqueued.get(), "同一用户只能成功占一次库存");
        assertEquals(threads - 1, repeat.get(), "其余请求应被判定为重复秒杀");
        assertEquals(0, other.get());

        awaitOrders(1, 10000);
        Thread.sleep(300);
        assertEquals(1, miaoshaOrderMapper.selectCount(null).intValue());
        assertEquals(1, orderInfoMapper.selectCount(null).intValue());
        assertEquals(1, flowCount(StockFlow.BIZ_HOLD), "同一用户只应有一条 HOLD 流水");
        assertEquals(9, activity().getWithHoldQuantity().intValue());
        assertEquals(10, activity().getRemainQuantity().intValue());
        assertEquals("9", redisTemplate.opsForValue().get(RedisKeys.stock(targetGoodsId)));
    }

    // ==================== 订单超时取消回补预扣库存 ====================

    @Test
    @DisplayName("订单超时未支付：取消订单、释放预扣 with_hold +1、写 RELEASE 流水、释放资格后可重新抢购")
    void timeoutOrder_cancelledAndStockRestored() throws Exception {
        seedActivity(5);
        Long targetGoodsId = goodsId;
        Long targetActivityId = activityId;
        User user = createUser("slowpay", User.ROLE_USER);
        String path = issuePath(user.getId(), targetGoodsId);
        miaoshaService.doMiaosha(user.getId(), path, targetGoodsId);
        awaitOrders(1, 10000);
        Thread.sleep(200);

        MiaoshaOrder mo = miaoshaOrderMapper.selectOne(new LambdaQueryWrapper<MiaoshaOrder>()
                .eq(MiaoshaOrder::getUserId, user.getId()));
        assertNotNull(mo);
        OrderInfo order = orderInfoMapper.selectById(mo.getOrderId());
        assertNotNull(order);
        assertEquals(OrderInfo.STATUS_UNPAID, order.getStatus().intValue());
        assertEquals(4, activity().getWithHoldQuantity().intValue());
        assertEquals(5, activity().getRemainQuantity().intValue());

        // 把下单时间改到 2 小时前（超过 30 分钟超时阈值），触发取消任务
        jdbcTemplate.update("UPDATE order_info SET create_date = ? WHERE id = ?",
                LocalDateTime.now().minusHours(2), order.getId());
        orderTimeoutTask.cancelTimeoutOrders();

        // 订单状态 -> 已取消
        assertEquals(OrderInfo.STATUS_CANCELLED, orderInfoMapper.selectById(order.getId()).getStatus().intValue());
        // 双字段：with_hold 回补 +1，remain 不变（未支付从未扣 remain）
        assertEquals(5, miaoshaGoodsMapper.selectById(targetActivityId).getWithHoldQuantity().intValue(), "with_hold 应回补");
        assertEquals(5, miaoshaGoodsMapper.selectById(targetActivityId).getRemainQuantity().intValue(), "remain 不变");
        // RELEASE 流水（幂等键 = 订单ID）
        assertEquals(1, flowCount(StockFlow.BIZ_RELEASE), "应有一条 RELEASE 流水");
        Map<String, Object> relFlow = jdbcTemplate.queryForMap(
                "SELECT biz_id, before_hold, after_hold FROM stock_flow WHERE biz_type = 'RELEASE'");
        assertEquals(String.valueOf(order.getId()), String.valueOf(relFlow.get("biz_id")));
        assertEquals(4, ((Number) relFlow.get("before_hold")).intValue());
        assertEquals(5, ((Number) relFlow.get("after_hold")).intValue());
        // Redis 库存回补、已购标记移除
        assertEquals("5", redisTemplate.opsForValue().get(RedisKeys.stock(targetGoodsId)));
        assertFalse(Boolean.TRUE.equals(redisTemplate.opsForSet()
                .isMember(RedisKeys.bought(targetGoodsId), String.valueOf(user.getId()))));
        // 秒杀订单记录删除，购买资格释放
        assertEquals(0, miaoshaOrderMapper.selectCount(new LambdaQueryWrapper<MiaoshaOrder>()
                .eq(MiaoshaOrder::getUserId, user.getId())).intValue());
        // 结果查询不再返回成功
        MiaoshaResultVO result = miaoshaService.getMiaoshaResult(user.getId(), targetGoodsId);
        assertEquals(MiaoshaResultVO.FAIL, result.getStatus().intValue());
        // 已取消订单不可支付
        JsonNode login = call(HttpMethod.POST, "/api/auth/login",
                Map.of("username", "slowpay", "password", "123456"), null);
        assertEquals(0, login.get("code").asInt());
        String userToken = login.get("data").get("token").asText();
        JsonNode payRes = call(HttpMethod.POST, "/api/order/pay", Map.of("orderId", order.getId()), userToken);
        assertEquals(ResultCode.ORDER_CANCELLED.getCode(), payRes.get("code").asInt());

        // 释放资格后，该用户可以重新秒杀成功（生成新的预扣单号与 HOLD 流水）
        String newPath = issuePath(user.getId(), targetGoodsId);
        miaoshaService.doMiaosha(user.getId(), newPath, targetGoodsId);
        awaitOrders(1, 10000);
        Thread.sleep(200);
        assertEquals(1, miaoshaOrderMapper.selectCount(new LambdaQueryWrapper<MiaoshaOrder>()
                .eq(MiaoshaOrder::getUserId, user.getId())).intValue(), "超时取消后应可重新抢购");
        assertEquals(4, activity().getWithHoldQuantity().intValue());
        assertEquals(5, activity().getRemainQuantity().intValue());
        assertEquals(2, flowCount(StockFlow.BIZ_HOLD), "重新抢购应生成第二条 HOLD 流水（新预扣单号）");
        assertEquals(2, flowDistinctBizId(StockFlow.BIZ_HOLD), "两次预扣的幂等键应不同");
    }

    // ==================== Redis 库存 key 丢失后的自愈 ====================

    @Test
    @DisplayName("Redis 库存 key 丢失（模拟 Redis 重启）：自动从 DB 回填 with_hold 库存与已购集合，防重复仍生效")
    void redisStockKeyLost_autoRecovery() throws Exception {
        seedActivity(3);
        Long targetGoodsId = goodsId;
        User u1 = createUser("recover1", User.ROLE_USER);
        String path1 = issuePath(u1.getId(), targetGoodsId);
        miaoshaService.doMiaosha(u1.getId(), path1, targetGoodsId);
        awaitOrders(1, 10000);
        Thread.sleep(200);

        // 模拟 Redis 重启后库存/已购 key 丢失
        redisTemplate.delete(List.of(RedisKeys.stock(targetGoodsId), RedisKeys.bought(targetGoodsId)));
        assertFalse(Boolean.TRUE.equals(redisTemplate.hasKey(RedisKeys.stock(targetGoodsId))));

        // 同一用户再次请求：自动回填 DB with_hold_quantity(2) 并从 DB 订单重建已购集合 -> 仍判定重复秒杀
        String path1b = issuePath(u1.getId(), targetGoodsId);
        BusinessException ex = org.junit.jupiter.api.Assertions.assertThrows(BusinessException.class,
                () -> miaoshaService.doMiaosha(u1.getId(), path1b, targetGoodsId));
        assertEquals(ResultCode.REPEAT_MIAOSHA.getCode(), ex.getCode());
        assertEquals("2", redisTemplate.opsForValue().get(RedisKeys.stock(targetGoodsId)));

        // 其他用户可正常扣减
        User u2 = createUser("recover2", User.ROLE_USER);
        String path2 = issuePath(u2.getId(), targetGoodsId);
        miaoshaService.doMiaosha(u2.getId(), path2, targetGoodsId);
        awaitOrders(2, 10000);
        Thread.sleep(200);
        assertEquals("1", redisTemplate.opsForValue().get(RedisKeys.stock(targetGoodsId)));
        assertEquals(1, activity().getWithHoldQuantity().intValue());
        assertEquals(3, activity().getRemainQuantity().intValue());
    }

    // ==================== 对账：差异报告 + 以 DB 为准 repair + REPAIR 流水 ====================

    @Test
    @DisplayName("对账：Redis 库存漂移 / key 缺失时输出差异报告、以 DB 为准 repair Redis 并写 REPAIR 流水留痕")
    void reconcile_detectsDrift_andRepairsWithFlow() throws Exception {
        int stock = 5;
        seedActivity(stock);
        Long targetGoodsId = goodsId;
        User u1 = createUser("drift1", User.ROLE_USER);
        String path = issuePath(u1.getId(), targetGoodsId);
        miaoshaService.doMiaosha(u1.getId(), path, targetGoodsId);
        awaitOrders(1, 10000);
        Thread.sleep(200);
        // 此时 DB with_hold = 4，Redis = 4，一致
        List<ReconcileReportVO> r1 = reconcileService.reconcile(targetGoodsId, true);
        assertEquals(1, r1.size());
        assertTrue(r1.get(0).isConsistent());
        assertFalse(r1.get(0).isRepaired());
        assertEquals(4, r1.get(0).getDbWithHold().intValue());
        assertEquals(4, r1.get(0).getRedisAvailable().intValue());
        assertEquals(0, r1.get(0).getDiff().intValue());

        // 制造漂移：Redis 库存被写坏为 99（例如白扣/脏数据）
        redisTemplate.opsForValue().set(RedisKeys.stock(targetGoodsId), "99");
        List<ReconcileReportVO> r2 = reconcileService.reconcile(targetGoodsId, true);
        ReconcileReportVO report2 = r2.get(0);
        assertFalse(report2.isConsistent(), "应检测到不一致");
        assertEquals(95, report2.getDiff().intValue(), "diff = Redis - DB with_hold");
        assertTrue(report2.isRepaired(), "应执行 repair");
        assertEquals(4, report2.getRepairedTo().intValue(), "以 DB with_hold_quantity 为准");
        assertTrue(report2.isFinalConsistent(), "修复后应一致");
        assertNotNull(report2.getRepairBizId());
        assertEquals("4", redisTemplate.opsForValue().get(RedisKeys.stock(targetGoodsId)), "Redis 已被修复为 DB 值");
        // REPAIR 流水留痕
        Map<String, Object> repairFlow = jdbcTemplate.queryForMap(
                "SELECT biz_id, action, before_hold, after_hold FROM stock_flow WHERE biz_type = 'REPAIR'");
        assertEquals(report2.getRepairBizId(), String.valueOf(repairFlow.get("biz_id")));
        assertEquals(StockFlow.ACTION_REPAIR, String.valueOf(repairFlow.get("action")));
        assertEquals(99, ((Number) repairFlow.get("before_hold")).intValue());
        assertEquals(4, ((Number) repairFlow.get("after_hold")).intValue());

        // 模拟 Redis key 丢失：对账发现缺失并按 DB 重建（含已购集合）
        redisTemplate.delete(List.of(RedisKeys.stock(targetGoodsId), RedisKeys.bought(targetGoodsId)));
        List<ReconcileReportVO> r3 = reconcileService.reconcile(targetGoodsId, true);
        ReconcileReportVO report3 = r3.get(0);
        assertFalse(report3.isRedisKeyExists());
        assertTrue(report3.isRepaired());
        assertEquals(4, report3.getRepairedTo().intValue());
        assertTrue(report3.isFinalConsistent());
        assertEquals("4", redisTemplate.opsForValue().get(RedisKeys.stock(targetGoodsId)));
        assertTrue(Boolean.TRUE.equals(redisTemplate.opsForSet()
                .isMember(RedisKeys.bought(targetGoodsId), String.valueOf(u1.getId()))), "已购集合应按 DB 订单重建");
        assertEquals(2, flowCount(StockFlow.BIZ_REPAIR), "两次修复应各留一条 REPAIR 流水");

        // 再次对账：一致，不再产生 REPAIR 流水
        List<ReconcileReportVO> r4 = reconcileService.reconcile(targetGoodsId, true);
        assertTrue(r4.get(0).isConsistent());
        assertFalse(r4.get(0).isRepaired());
        assertEquals(2, flowCount(StockFlow.BIZ_REPAIR));
    }
}
