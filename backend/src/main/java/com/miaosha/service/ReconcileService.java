package com.miaosha.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
import com.miaosha.util.RedisKeys;
import com.miaosha.vo.ReconcileReportVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 库存对账（最终一致性）：
 * 校验 Redis 预扣库存 == DB with_hold_quantity，并校验双字段 / 订单不变量；
 * 发现不一致时以 DB 为准 repair Redis（库存 key + 已购集合 + 售罄标记），并写 REPAIR 流水留痕。
 *
 * 说明：Redis 是“能不能卖”的闸门，DB 是最终事实源。预扣成功但 DB 扣减失败（白扣）时，
 * 宁可少卖不可超卖；对账会把 Redis 库存对齐回 DB，使白扣名额重新可售。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReconcileService {

    private final MiaoshaGoodsMapper miaoshaGoodsMapper;
    private final GoodsMapper goodsMapper;
    private final MiaoshaOrderMapper miaoshaOrderMapper;
    private final OrderInfoMapper orderInfoMapper;
    private final StockFlowMapper stockFlowMapper;
    private final StringRedisTemplate redisTemplate;
    private final LocalSoldOutCache soldOutCache;

    /**
     * @param goodsId 指定商品；null 表示全部秒杀活动
     * @param repair  发现 Redis 与 DB 不一致时是否执行修复
     */
    public List<ReconcileReportVO> reconcile(Long goodsId, boolean repair) {
        List<MiaoshaGoods> activities;
        if (goodsId == null) {
            activities = miaoshaGoodsMapper.selectList(
                    new LambdaQueryWrapper<MiaoshaGoods>().orderByAsc(MiaoshaGoods::getId));
        } else {
            MiaoshaGoods one = miaoshaGoodsMapper.selectOne(
                    new LambdaQueryWrapper<MiaoshaGoods>().eq(MiaoshaGoods::getGoodsId, goodsId));
            activities = one == null ? List.of() : List.of(one);
        }
        List<ReconcileReportVO> reports = new ArrayList<>();
        for (MiaoshaGoods mg : activities) {
            reports.add(reconcileOne(mg, repair));
        }
        return reports;
    }

    private ReconcileReportVO reconcileOne(MiaoshaGoods mg, boolean repair) {
        ReconcileReportVO report = new ReconcileReportVO();
        Long goodsId = mg.getGoodsId();
        report.setActivityId(mg.getId());
        report.setGoodsId(goodsId);
        Goods goods = goodsMapper.selectById(goodsId);
        report.setGoodsName(goods == null ? null : goods.getGoodsName());

        int total = mg.getTotalStock() == null ? 0 : mg.getTotalStock();
        int dbHold = mg.getWithHoldQuantity() == null ? 0 : mg.getWithHoldQuantity();
        int dbRemain = mg.getRemainQuantity() == null ? 0 : mg.getRemainQuantity();
        report.setTotalStock(total);
        report.setDbWithHold(dbHold);
        report.setDbRemain(dbRemain);

        // Redis 当前库存
        String redisRaw = redisTemplate.opsForValue().get(RedisKeys.stock(goodsId));
        Integer redisAvailable = null;
        if (redisRaw != null) {
            try {
                redisAvailable = Integer.parseInt(redisRaw);
            } catch (NumberFormatException ignored) {
                // 非法值视为缺失
            }
        }
        boolean exists = redisAvailable != null;
        report.setRedisKeyExists(exists);
        report.setRedisAvailable(redisAvailable);
        Integer diff = exists ? redisAvailable - dbHold : null;
        report.setDiff(diff);

        // 不变量校验（均以 DB 为准）
        long orderCount = nvlLong(miaoshaOrderMapper.selectCount(new LambdaQueryWrapper<MiaoshaOrder>()
                .eq(MiaoshaOrder::getGoodsId, goodsId)));
        long paidCount = nvlLong(orderInfoMapper.selectCount(new LambdaQueryWrapper<OrderInfo>()
                .eq(OrderInfo::getGoodsId, goodsId).eq(OrderInfo::getStatus, OrderInfo.STATUS_PAID)));
        boolean stockInvariant = dbHold >= 0 && dbRemain >= 0 && dbHold <= dbRemain && dbRemain <= total;
        boolean holdInvariant = (total - dbHold) == orderCount;
        boolean payInvariant = (total - dbRemain) == paidCount;
        report.setStockInvariant(stockInvariant);
        report.setHoldInvariant(holdInvariant);
        report.setPayInvariant(payInvariant);

        boolean redisMatch = exists && diff != null && diff == 0;
        boolean consistent = redisMatch && stockInvariant && holdInvariant && payInvariant;
        report.setConsistent(consistent);

        List<String> messages = new ArrayList<>();
        // 不一致 → 以 DB with_hold_quantity 为准 repair Redis（宁可少卖不可超卖），并写 REPAIR 流水
        if (!redisMatch && repair) {
            int target = Math.max(0, dbHold);
            String bizId = "R" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
            StockFlow flow = new StockFlow();
            flow.setBizType(StockFlow.BIZ_REPAIR);
            flow.setBizId(bizId);
            flow.setActivityId(mg.getId());
            flow.setGoodsId(goodsId);
            flow.setAction(StockFlow.ACTION_REPAIR);
            flow.setQuantity(exists ? Math.abs(diff) : target);
            flow.setBeforeHold(exists ? redisAvailable : -1);
            flow.setAfterHold(target);
            flow.setBeforeRemain(dbRemain);
            flow.setAfterRemain(dbRemain);
            flow.setRemark(exists
                    ? "对账修复：Redis 库存 " + redisAvailable + " -> DB with_hold_quantity " + target
                    : "对账修复：Redis 库存 key 缺失，按 DB with_hold_quantity 重建为 " + target);
            stockFlowMapper.insert(flow);

            redisTemplate.opsForValue().set(RedisKeys.stock(goodsId), String.valueOf(target));
            List<MiaoshaOrder> orders = miaoshaOrderMapper.selectList(new LambdaQueryWrapper<MiaoshaOrder>()
                    .eq(MiaoshaOrder::getGoodsId, goodsId));
            redisTemplate.delete(RedisKeys.bought(goodsId));
            if (!orders.isEmpty()) {
                String[] userIds = orders.stream().map(o -> String.valueOf(o.getUserId())).toArray(String[]::new);
                redisTemplate.opsForSet().add(RedisKeys.bought(goodsId), userIds);
            }
            if (target <= 0) {
                soldOutCache.markSoldOut(goodsId);
            } else {
                soldOutCache.clear(goodsId);
            }
            report.setRepaired(true);
            report.setRepairedTo(target);
            report.setRepairBizId(bizId);
            messages.add(exists
                    ? "Redis 库存与 DB 不一致（Redis=" + redisAvailable + "，DB with_hold=" + dbHold
                    + "），已以 DB 为准修复为 " + target + " 并记录 REPAIR 流水"
                    : "Redis 库存 key 缺失，已按 DB with_hold_quantity 重建为 " + target + " 并记录 REPAIR 流水");
        } else if (!redisMatch) {
            messages.add(exists ? "Redis 库存与 DB 不一致：diff=" + diff + "（未执行修复）"
                    : "Redis 库存 key 缺失（未执行修复）");
        }
        if (!stockInvariant) {
            messages.add("库存不变量被破坏：需满足 0 <= with_hold_quantity <= remain_quantity <= total_stock");
        }
        if (!holdInvariant) {
            messages.add("预扣不变量不一致：total - with_hold=" + (total - dbHold) + "，实际秒杀订单数=" + orderCount);
        }
        if (!payInvariant) {
            messages.add("成交不变量不一致：total - remain=" + (total - dbRemain) + "，实际已支付订单数=" + paidCount);
        }
        if (messages.isEmpty()) {
            messages.add("一致");
        }

        boolean finalRedisMatch = redisMatch || report.isRepaired();
        boolean finalConsistent = finalRedisMatch && stockInvariant && holdInvariant && payInvariant;
        report.setFinalConsistent(finalConsistent);
        report.setMessage(String.join("；", messages));
        if (!consistent) {
            log.warn("对账发现异常 goodsId={}: {}（repaired={}, finalConsistent={}）",
                    goodsId, report.getMessage(), report.isRepaired(), finalConsistent);
        }
        return report;
    }

    private static long nvlLong(Long value) {
        return value == null ? 0L : value;
    }
}
