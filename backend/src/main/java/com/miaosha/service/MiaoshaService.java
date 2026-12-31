package com.miaosha.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.miaosha.common.BusinessException;
import com.miaosha.common.RedisHelper;
import com.miaosha.common.ResultCode;
import com.miaosha.config.AppProperties;
import com.miaosha.config.LuaScripts;
import com.miaosha.dto.PathDTO;
import com.miaosha.entity.Goods;
import com.miaosha.entity.MiaoshaGoods;
import com.miaosha.entity.MiaoshaOrder;
import com.miaosha.entity.OrderInfo;
import com.miaosha.entity.StockFlow;
import com.miaosha.mapper.GoodsMapper;
import com.miaosha.mapper.MiaoshaGoodsMapper;
import com.miaosha.mapper.MiaoshaOrderMapper;
import com.miaosha.mapper.OrderInfoMapper;
import com.miaosha.mapper.StockFlowMapper;
import com.miaosha.mq.MiaoshaMessage;
import com.miaosha.mq.MiaoshaOrderProducer;
import com.miaosha.mq.OrderProcessResult;
import com.miaosha.mq.ProcessOutcome;
import com.miaosha.util.CaptchaUtil;
import com.miaosha.util.RedisKeys;
import com.miaosha.vo.CaptchaVO;
import com.miaosha.vo.MiaoshaGoodsVO;
import com.miaosha.vo.MiaoshaResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 秒杀核心服务（四段式库存闸门）：
 * 1) 本地内存售罄标记（不访问 Redis）→ 2) Redis Lua 原子预扣（防重 + 扣减 + 记录用户）
 * → 3) Kafka 异步削峰（预扣成功即返回“已受理”）→ 4) 消费者 DB 条件扣减（with_hold_quantity > 0）+ 流水幂等
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MiaoshaService {

    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final MiaoshaGoodsMapper miaoshaGoodsMapper;
    private final GoodsMapper goodsMapper;
    private final MiaoshaOrderMapper miaoshaOrderMapper;
    private final OrderInfoMapper orderInfoMapper;
    private final StockFlowMapper stockFlowMapper;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final RedisHelper redisHelper;
    private final LuaScripts luaScripts;
    private final AppProperties appProperties;
    private final LocalSoldOutCache soldOutCache;
    private final MiaoshaOrderProducer orderProducer;

    // ==================== 展示（缓存 + 实时字段） ====================

    public List<MiaoshaGoodsVO> listMiaoshaGoods() {
        List<MiaoshaGoodsVO> list = redisHelper.getJson(RedisKeys.CACHE_LIST, new TypeReference<List<MiaoshaGoodsVO>>() {
        });
        if (list == null) {
            list = buildVoList(miaoshaGoodsMapper.selectList(
                    new LambdaQueryWrapper<MiaoshaGoods>().orderByAsc(MiaoshaGoods::getId)));
            redisHelper.setJson(RedisKeys.CACHE_LIST, list, appProperties.getCache().getTtlSeconds());
        }
        long now = System.currentTimeMillis();
        for (MiaoshaGoodsVO vo : list) {
            refreshLiveFields(vo, now);
        }
        // 进行中优先展示，其次即将开始，最后已结束
        list.sort(Comparator.comparingInt((MiaoshaGoodsVO vo) -> statusRank(vo.getStatus()))
                .thenComparing(MiaoshaGoodsVO::getStartTime, Comparator.nullsLast(Long::compareTo)));
        return list;
    }

    public MiaoshaGoodsVO getMiaoshaDetail(Long goodsId) {
        MiaoshaGoodsVO vo = redisHelper.getJson(RedisKeys.cacheDetail(goodsId), MiaoshaGoodsVO.class);
        if (vo == null) {
            MiaoshaGoods activity = findActivity(goodsId);
            if (activity == null) {
                throw new BusinessException(ResultCode.MIAOSHA_NOT_EXIST);
            }
            vo = buildVo(activity, goodsMapper.selectById(goodsId));
            redisHelper.setJson(RedisKeys.cacheDetail(goodsId), vo, appProperties.getCache().getTtlSeconds());
        }
        refreshLiveFields(vo, System.currentTimeMillis());
        return vo;
    }

    /**
     * 秒杀热路径使用：只从 Redis 详情缓存读取活动元信息（开始/结束时间），缓存失效时才回源 DB
     */
    private MiaoshaGoodsVO getCachedActivity(Long goodsId) {
        MiaoshaGoodsVO vo = redisHelper.getJson(RedisKeys.cacheDetail(goodsId), MiaoshaGoodsVO.class);
        if (vo != null) {
            return vo;
        }
        MiaoshaGoods activity = findActivity(goodsId);
        if (activity == null) {
            return null;
        }
        vo = buildVo(activity, goodsMapper.selectById(goodsId));
        redisHelper.setJson(RedisKeys.cacheDetail(goodsId), vo, appProperties.getCache().getTtlSeconds());
        return vo;
    }

    // ==================== 验证码 & 隐藏秒杀地址 ====================

    public CaptchaVO getCaptcha(Long goodsId) {
        if (getCachedActivity(goodsId) == null) {
            throw new BusinessException(ResultCode.MIAOSHA_NOT_EXIST);
        }
        CaptchaUtil.Captcha captcha = CaptchaUtil.generate();
        String captchaId = UUID.randomUUID().toString().replace("-", "");
        redisTemplate.opsForValue().set(RedisKeys.captcha(captchaId), captcha.answer(),
                Duration.ofSeconds(appProperties.getMiaosha().getCaptchaTtlSeconds()));
        return new CaptchaVO(captchaId, CaptchaUtil.toPngDataUrl(captcha.text()));
    }

    /**
     * 校验验证码并发放一次性（TTL 内有效）的随机秒杀地址：
     * 秒杀开始前不发放，避免脚本提前拿到地址刷接口
     */
    public String getMiaoshaPath(Long userId, PathDTO dto) {
        Long goodsId = dto.getGoodsId();
        MiaoshaGoodsVO activity = getCachedActivity(goodsId);
        if (activity == null) {
            throw new BusinessException(ResultCode.MIAOSHA_NOT_EXIST);
        }
        long now = System.currentTimeMillis();
        if (now < activity.getStartTime()) {
            throw new BusinessException(ResultCode.MIAOSHA_NOT_START);
        }
        if (now > activity.getEndTime()) {
            throw new BusinessException(ResultCode.MIAOSHA_END);
        }
        if (appProperties.getMiaosha().isCaptchaEnabled()) {
            if (!StringUtils.hasText(dto.getCaptchaId()) || !StringUtils.hasText(dto.getCaptchaCode())) {
                throw new BusinessException(ResultCode.CAPTCHA_ERROR, "请输入验证码");
            }
            String key = RedisKeys.captcha(dto.getCaptchaId());
            String expected = redisTemplate.opsForValue().get(key);
            // 一次性验证码：无论对错都立即失效，防暴力枚举
            redisTemplate.delete(key);
            if (expected == null || !expected.equals(dto.getCaptchaCode().trim())) {
                throw new BusinessException(ResultCode.CAPTCHA_ERROR);
            }
        }
        String path = UUID.randomUUID().toString().replace("-", "");
        redisTemplate.opsForValue().set(RedisKeys.path(userId, goodsId), path,
                Duration.ofSeconds(appProperties.getMiaosha().getPathTtlSeconds()));
        return path;
    }

    // ==================== 秒杀下单（四段式库存闸门） ====================

    public void doMiaosha(Long userId, String path, Long goodsId) {
        // 1) 校验隐藏秒杀地址（必须由 /path 接口针对当前用户+商品签发）
        String expectedPath = redisTemplate.opsForValue().get(RedisKeys.path(userId, goodsId));
        if (expectedPath == null || !expectedPath.equals(path)) {
            throw new BusinessException(ResultCode.PATH_INVALID);
        }
        // 2) 活动时间校验
        MiaoshaGoodsVO activity = getCachedActivity(goodsId);
        if (activity == null) {
            throw new BusinessException(ResultCode.MIAOSHA_NOT_EXIST);
        }
        long now = System.currentTimeMillis();
        if (now < activity.getStartTime()) {
            throw new BusinessException(ResultCode.MIAOSHA_NOT_START);
        }
        if (now > activity.getEndTime()) {
            throw new BusinessException(ResultCode.MIAOSHA_END);
        }
        // 3) 第一层闸门：本地内存售罄标记，命中直接失败，不访问 Redis
        if (soldOutCache.isSoldOut(goodsId)) {
            throw new BusinessException(ResultCode.MIAOSHA_OVER);
        }
        // 4) 第二层闸门：Redis Lua 原子预扣（已购校验 + 库存判断 + 扣减 + 记录用户，单脚本原子执行）
        String stockKey = RedisKeys.stock(goodsId);
        String boughtKey = RedisKeys.bought(goodsId);
        Long result = redisTemplate.execute(luaScripts.getStockDeduct(), List.of(stockKey, boughtKey),
                String.valueOf(userId));
        if (result != null && result == -1L) {
            // 库存未预热（如 Redis 重启后 key 丢失）：从 DB with_hold_quantity 回填并重建已购集合后重试一次
            if (!preheatStockFromDb(goodsId)) {
                throw new BusinessException(ResultCode.MIAOSHA_NOT_EXIST);
            }
            result = redisTemplate.execute(luaScripts.getStockDeduct(), List.of(stockKey, boughtKey),
                    String.valueOf(userId));
        }
        if (result == null) {
            throw new BusinessException(ResultCode.SERVER_ERROR);
        }
        if (result == 0L) {
            soldOutCache.markSoldOut(goodsId);
            throw new BusinessException(ResultCode.MIAOSHA_OVER);
        }
        if (result == 2L) {
            throw new BusinessException(ResultCode.REPEAT_MIAOSHA);
        }
        if (result != 1L) {
            throw new BusinessException(ResultCode.SERVER_ERROR);
        }
        soldOutCache.clear(goodsId);

        // 5) 第三层闸门：先写“排队中”结果，再投递 Kafka 消息；只要消息被 Kafka 确认即返回“已受理”
        //    （先写结果可避免消费者先写成功结果又被覆盖回排队中）
        String resultKey = RedisKeys.result(userId, goodsId);
        String holdBizId = "H" + UUID.randomUUID().toString().replace("-", "");
        try {
            redisTemplate.opsForValue().set(resultKey, objectMapper.writeValueAsString(MiaoshaResultVO.queueing()),
                    Duration.ofSeconds(appProperties.getMiaosha().getResultTtlSeconds()));
            orderProducer.sendOrderMessage(new MiaoshaMessage(userId, goodsId, activity.getId(), holdBizId));
        } catch (Exception e) {
            log.error("投递秒杀下单消息失败，回补 Redis 预扣 userId={} goodsId={}", userId, goodsId, e);
            // 消息没有进入 Kafka：预扣可以安全回滚（回补库存 + 移除已购标记），避免库存泄漏
            redisTemplate.execute(luaScripts.getStockRestore(), List.of(stockKey, boughtKey),
                    String.valueOf(userId), "1");
            soldOutCache.clear(goodsId);
            redisTemplate.delete(resultKey);
            if (e instanceof BusinessException be) {
                throw be;
            }
            throw new BusinessException(ResultCode.SERVER_ERROR);
        }
    }

    /**
     * 查询秒杀结果：优先读 Redis 结果缓存；结果 key 不存在时以 DB 订单兜底
     */
    public MiaoshaResultVO getMiaoshaResult(Long userId, Long goodsId) {
        MiaoshaResultVO cached = redisHelper.getJson(RedisKeys.result(userId, goodsId), MiaoshaResultVO.class);
        if (cached != null && cached.getStatus() != null) {
            return cached;
        }
        MiaoshaOrder order = miaoshaOrderMapper.selectOne(new LambdaQueryWrapper<MiaoshaOrder>()
                .eq(MiaoshaOrder::getUserId, userId).eq(MiaoshaOrder::getGoodsId, goodsId));
        if (order != null) {
            OrderInfo orderInfo = orderInfoMapper.selectById(order.getOrderId());
            if (orderInfo != null && Integer.valueOf(OrderInfo.STATUS_CANCELLED).equals(orderInfo.getStatus())) {
                return MiaoshaResultVO.fail("订单已超时取消");
            }
            return MiaoshaResultVO.success(order.getOrderId());
        }
        if (Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(RedisKeys.bought(goodsId), String.valueOf(userId)))) {
            return MiaoshaResultVO.queueing();
        }
        return MiaoshaResultVO.fail("未参与秒杀或记录已过期");
    }

    /**
     * 异步下单（Kafka 消费者调用，事务内只做 DB 写）：
     * 幂等检查 → DB 条件扣减 with_hold_quantity → 写 stock_flow 幂等流水 → 建订单 / 秒杀订单。
     * 结果写回 Redis 由消费者在事务提交后完成；任何异常回滚事务并向上抛出，交给 Kafka 重试 / 死信。
     */
    @Transactional(rollbackFor = Exception.class)
    public OrderProcessResult processOrder(MiaoshaMessage msg) {
        Long userId = msg.getUserId();
        Long goodsId = msg.getGoodsId();
        // 幂等：DB 已有订单（MQ 重复投递）→ 直接返回成功，不再扣库存、不再写流水
        MiaoshaOrder exist = miaoshaOrderMapper.selectOne(new LambdaQueryWrapper<MiaoshaOrder>()
                .eq(MiaoshaOrder::getUserId, userId).eq(MiaoshaOrder::getGoodsId, goodsId));
        if (exist != null) {
            return OrderProcessResult.duplicate(exist.getOrderId());
        }
        Goods goods = goodsMapper.selectById(goodsId);
        MiaoshaGoods activity = findActivity(goodsId);
        if (goods == null || activity == null) {
            return OrderProcessResult.soldOut();
        }
        int beforeHold = activity.getWithHoldQuantity() == null ? 0 : activity.getWithHoldQuantity();
        int beforeRemain = activity.getRemainQuantity() == null ? 0 : activity.getRemainQuantity();

        // 第四层闸门：DB 条件扣减（with_hold_quantity > 0），影响行数 0 视为未抢到（不是异常）
        int updated = miaoshaGoodsMapper.reduceHold(goodsId);
        if (updated == 0) {
            return OrderProcessResult.soldOut();
        }
        // 库存流水 + 幂等键：uk_biz(HOLD, 预扣单号 holdBizId) 唯一索引，重复消息只生效一次
        // 预扣单号在 doMiaosha 预扣成功时生成并随消息投递；消息重投保持不变，用户超时取消后重新抢购会生成新单号
        String holdBizId = msg.getHoldBizId() != null ? msg.getHoldBizId()
                : activity.getId() + ":" + goodsId + ":" + userId;
        StockFlow flow = new StockFlow();
        flow.setBizType(StockFlow.BIZ_HOLD);
        flow.setBizId(holdBizId);
        flow.setActivityId(activity.getId());
        flow.setGoodsId(goodsId);
        flow.setUserId(userId);
        flow.setAction(StockFlow.ACTION_DEDUCT);
        flow.setQuantity(1);
        flow.setBeforeHold(beforeHold);
        flow.setAfterHold(beforeHold - 1);
        flow.setBeforeRemain(beforeRemain);
        flow.setAfterRemain(beforeRemain);
        flow.setRemark("秒杀预扣：with_hold_quantity -1（预扣单 " + holdBizId + "）");
        stockFlowMapper.insert(flow);

        OrderInfo order = new OrderInfo();
        order.setUserId(userId);
        order.setGoodsId(goodsId);
        order.setGoodsName(goods.getGoodsName());
        order.setGoodsCount(1);
        order.setGoodsPrice(activity.getMiaoshaPrice());
        order.setOrderChannel(1);
        order.setStatus(OrderInfo.STATUS_UNPAID);
        order.setCreateDate(LocalDateTime.now());
        orderInfoMapper.insert(order);

        MiaoshaOrder miaoshaOrder = new MiaoshaOrder();
        miaoshaOrder.setUserId(userId);
        miaoshaOrder.setOrderId(order.getId());
        miaoshaOrder.setGoodsId(goodsId);
        miaoshaOrder.setCreateDate(LocalDateTime.now());
        miaoshaOrderMapper.insert(miaoshaOrder); // 唯一索引 (user_id, goods_id) 兜底防一人多单

        return OrderProcessResult.success(order.getId());
    }

    /**
     * 幂等查询：该用户在该商品上是否已有订单（唯一索引冲突/重复投递时用于纠正结果）
     */
    public OrderProcessResult findExistingOrder(Long userId, Long goodsId) {
        MiaoshaOrder exist = miaoshaOrderMapper.selectOne(new LambdaQueryWrapper<MiaoshaOrder>()
                .eq(MiaoshaOrder::getUserId, userId).eq(MiaoshaOrder::getGoodsId, goodsId));
        if (exist != null) {
            return OrderProcessResult.duplicate(exist.getOrderId());
        }
        return OrderProcessResult.soldOut();
    }

    /**
     * DB 预扣余量已为 0（售罄）时的收尾：Redis 库存归零、释放该用户已购标记、本地标记售罄、写失败结果。
     * 宁可少卖不可超卖：Redis 已扣的名额不退回，等待对账以 DB 为准修复。
     */
    public void handleSoldOut(Long userId, Long goodsId) {
        redisTemplate.opsForValue().set(RedisKeys.stock(goodsId), "0");
        redisTemplate.opsForSet().remove(RedisKeys.bought(goodsId), String.valueOf(userId));
        soldOutCache.markSoldOut(goodsId);
        setResultFail(userId, goodsId, "商品已售罄");
    }

    public void setResultSuccess(Long userId, Long goodsId, Long orderId) {
        writeResult(userId, goodsId, MiaoshaResultVO.success(orderId));
    }

    public void setResultFail(Long userId, Long goodsId, String reason) {
        writeResult(userId, goodsId, MiaoshaResultVO.fail(reason));
    }

    private void writeResult(Long userId, Long goodsId, MiaoshaResultVO vo) {
        try {
            redisTemplate.opsForValue().set(RedisKeys.result(userId, goodsId), objectMapper.writeValueAsString(vo),
                    Duration.ofSeconds(appProperties.getMiaosha().getResultTtlSeconds()));
        } catch (Exception e) {
            log.warn("写入秒杀结果失败 userId={} goodsId={}: {}", userId, goodsId, e.getMessage());
        }
    }

    // ==================== 预热 / 重置 / 缓存 ====================

    /**
     * 启动预热：
     * 1) Redis 库存 SETNX = DB with_hold_quantity（不覆盖运行中的库存，应用重启安全）
     * 2) 秒杀列表、详情缓存预热
     * 3) 按 DB 订单重建已购集合；按 DB + Redis 库存重建本地售罄标记
     */
    public void warmUp() {
        soldOutCache.clearAll();
        List<MiaoshaGoods> activities = miaoshaGoodsMapper.selectList(
                new LambdaQueryWrapper<MiaoshaGoods>().orderByAsc(MiaoshaGoods::getId));
        for (MiaoshaGoods mg : activities) {
            int dbStock = mg.getWithHoldQuantity() == null ? 0 : mg.getWithHoldQuantity();
            redisTemplate.opsForValue().setIfAbsent(RedisKeys.stock(mg.getGoodsId()), String.valueOf(Math.max(0, dbStock)));
            // 按 DB 订单重建已购集合（幂等）：兼容 Redis 重启后已购标记丢失，防止同一用户重复下单
            List<MiaoshaOrder> orders = miaoshaOrderMapper.selectList(new LambdaQueryWrapper<MiaoshaOrder>()
                    .select(MiaoshaOrder::getUserId)
                    .eq(MiaoshaOrder::getGoodsId, mg.getGoodsId()));
            if (!orders.isEmpty()) {
                String[] userIds = orders.stream().map(o -> String.valueOf(o.getUserId())).toArray(String[]::new);
                redisTemplate.opsForSet().add(RedisKeys.bought(mg.getGoodsId()), userIds);
            }
        }
        List<MiaoshaGoodsVO> list = buildVoList(activities);
        long ttl = appProperties.getCache().getTtlSeconds();
        redisHelper.setJson(RedisKeys.CACHE_LIST, list, ttl);
        for (MiaoshaGoodsVO vo : list) {
            redisHelper.setJson(RedisKeys.cacheDetail(vo.getGoodsId()), vo, ttl);
        }
        for (MiaoshaGoods mg : activities) {
            int dbStock = mg.getWithHoldQuantity() == null ? 0 : mg.getWithHoldQuantity();
            int redisStock = parseStock(redisTemplate.opsForValue().get(RedisKeys.stock(mg.getGoodsId())));
            if (dbStock <= 0 || redisStock <= 0) {
                soldOutCache.markSoldOut(mg.getGoodsId());
            }
        }
        log.info("预热完成：{} 个秒杀活动，Redis 库存按 DB with_hold_quantity 加载，缓存已预热", activities.size());
    }

    /**
     * Redis 库存 key 丢失时从 DB 回填库存（with_hold_quantity），并按 DB 订单重建已购集合
     */
    private boolean preheatStockFromDb(Long goodsId) {
        MiaoshaGoods activity = findActivity(goodsId);
        if (activity == null) {
            return false;
        }
        int stock = activity.getWithHoldQuantity() == null ? 0 : activity.getWithHoldQuantity();
        redisTemplate.opsForValue().set(RedisKeys.stock(goodsId), String.valueOf(Math.max(0, stock)));
        List<MiaoshaOrder> orders = miaoshaOrderMapper.selectList(
                new LambdaQueryWrapper<MiaoshaOrder>().eq(MiaoshaOrder::getGoodsId, goodsId));
        if (!orders.isEmpty()) {
            redisTemplate.delete(RedisKeys.bought(goodsId));
            String[] userIds = orders.stream().map(o -> String.valueOf(o.getUserId())).toArray(String[]::new);
            redisTemplate.opsForSet().add(RedisKeys.bought(goodsId), userIds);
        }
        if (stock <= 0) {
            soldOutCache.markSoldOut(goodsId);
        } else {
            soldOutCache.clear(goodsId);
        }
        log.info("已从 DB 回填 Redis 库存 goodsId={} with_hold_quantity={} bought={}", goodsId, stock, orders.size());
        return true;
    }

    /**
     * 重置活动运行态（压测/演示用）：清空已购集合、结果/路径 key，按指定库存重设 Redis 库存并清缓存
     */
    public void resetActivityRuntime(Long goodsId, int stock) {
        redisTemplate.delete(RedisKeys.bought(goodsId));
        redisHelper.deleteByPattern(RedisKeys.resultPattern(goodsId));
        redisHelper.deleteByPattern(RedisKeys.pathPattern(goodsId));
        redisTemplate.opsForValue().set(RedisKeys.stock(goodsId), String.valueOf(Math.max(0, stock)));
        if (stock <= 0) {
            soldOutCache.markSoldOut(goodsId);
        } else {
            soldOutCache.clear(goodsId);
        }
        evictMiaoshaCache();
    }

    /**
     * 新活动预热：设置 Redis 库存、清理售罄标记与展示缓存
     */
    public void preheatNewActivity(Long goodsId, int stock) {
        redisTemplate.delete(RedisKeys.bought(goodsId));
        redisTemplate.opsForValue().set(RedisKeys.stock(goodsId), String.valueOf(Math.max(0, stock)));
        if (stock <= 0) {
            soldOutCache.markSoldOut(goodsId);
        } else {
            soldOutCache.clear(goodsId);
        }
        evictMiaoshaCache();
    }

    public void evictMiaoshaCache() {
        redisTemplate.delete(RedisKeys.CACHE_LIST);
        redisHelper.deleteByPattern(RedisKeys.CACHE_DETAIL_PREFIX + "*");
    }

    public MiaoshaGoods findActivity(Long goodsId) {
        return miaoshaGoodsMapper.selectOne(new LambdaQueryWrapper<MiaoshaGoods>()
                .eq(MiaoshaGoods::getGoodsId, goodsId));
    }

    public MiaoshaGoods requireActivity(Long id) {
        MiaoshaGoods activity = miaoshaGoodsMapper.selectById(id);
        if (activity == null) {
            throw new BusinessException(ResultCode.MIAOSHA_NOT_EXIST);
        }
        return activity;
    }

    // ==================== 内部工具 ====================

    private List<MiaoshaGoodsVO> buildVoList(List<MiaoshaGoods> activities) {
        List<MiaoshaGoodsVO> list = new ArrayList<>();
        if (activities == null || activities.isEmpty()) {
            return list;
        }
        Set<Long> goodsIds = activities.stream().map(MiaoshaGoods::getGoodsId).collect(Collectors.toSet());
        Map<Long, Goods> goodsMap = goodsMapper.selectBatchIds(goodsIds).stream()
                .collect(Collectors.toMap(Goods::getId, g -> g));
        for (MiaoshaGoods mg : activities) {
            list.add(buildVo(mg, goodsMap.get(mg.getGoodsId())));
        }
        return list;
    }

    private MiaoshaGoodsVO buildVo(MiaoshaGoods mg, Goods goods) {
        MiaoshaGoodsVO vo = new MiaoshaGoodsVO();
        vo.setId(mg.getId());
        vo.setGoodsId(mg.getGoodsId());
        vo.setMiaoshaPrice(mg.getMiaoshaPrice());
        // 展示口径：剩余库存默认取预扣余量（运行中会被 Redis 实时库存覆盖）
        vo.setStockCount(mg.getWithHoldQuantity());
        vo.setTotalStock(mg.getTotalStock());
        vo.setStartDate(formatDateTime(mg.getStartDate()));
        vo.setEndDate(formatDateTime(mg.getEndDate()));
        vo.setStartTime(toMillis(mg.getStartDate()));
        vo.setEndTime(toMillis(mg.getEndDate()));
        if (goods != null) {
            vo.setGoodsName(goods.getGoodsName());
            vo.setGoodsTitle(goods.getGoodsTitle());
            vo.setGoodsImg(goods.getGoodsImg());
            vo.setGoodsDetail(goods.getGoodsDetail());
            vo.setGoodsPrice(goods.getGoodsPrice());
        }
        return vo;
    }

    /**
     * 每次请求实时计算活动状态与倒计时；进行中的活动用 Redis 预扣库存作为实时剩余库存展示
     */
    private void refreshLiveFields(MiaoshaGoodsVO vo, long now) {
        int status;
        long remain;
        long start = vo.getStartTime() == null ? 0L : vo.getStartTime();
        long end = vo.getEndTime() == null ? 0L : vo.getEndTime();
        if (now < start) {
            status = 0;
            remain = (start - now + 999) / 1000;
        } else if (now <= end) {
            status = 1;
            remain = (end - now) / 1000;
        } else {
            status = 2;
            remain = 0L;
        }
        vo.setStatus(status);
        vo.setRemainSeconds(remain);
        if (status == 1) {
            String stock = redisTemplate.opsForValue().get(RedisKeys.stock(vo.getGoodsId()));
            if (stock != null) {
                try {
                    vo.setStockCount(Math.max(0, Integer.parseInt(stock)));
                } catch (NumberFormatException ignored) {
                    // 保留缓存中的库存值
                }
            }
        }
    }

    private int statusRank(Integer status) {
        if (status == null) {
            return 9;
        }
        return status == 1 ? 0 : status == 0 ? 1 : 2;
    }

    private int parseStock(String value) {
        if (value == null) {
            return 0;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String formatDateTime(LocalDateTime time) {
        return time == null ? null : time.format(DATE_TIME_FORMATTER);
    }

    private static long toMillis(LocalDateTime time) {
        return time == null ? 0L : time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }
}
