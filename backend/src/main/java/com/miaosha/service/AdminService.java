package com.miaosha.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.miaosha.common.BusinessException;
import com.miaosha.common.ResultCode;
import com.miaosha.dto.AdminGoodsDTO;
import com.miaosha.dto.AdminMiaoshaDTO;
import com.miaosha.dto.AdminMiaoshaUpdateDTO;
import com.miaosha.dto.ResetMiaoshaDTO;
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
import com.miaosha.vo.MiaoshaGoodsVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminService {

    private final GoodsMapper goodsMapper;
    private final MiaoshaGoodsMapper miaoshaGoodsMapper;
    private final OrderInfoMapper orderInfoMapper;
    private final MiaoshaOrderMapper miaoshaOrderMapper;
    private final StockFlowMapper stockFlowMapper;
    private final GoodsService goodsService;
    private final MiaoshaService miaoshaService;

    public Goods createGoods(AdminGoodsDTO dto) {
        Goods goods = new Goods();
        goods.setGoodsName(dto.getGoodsName());
        goods.setGoodsTitle(StringUtils.hasText(dto.getGoodsTitle()) ? dto.getGoodsTitle() : dto.getGoodsName());
        goods.setGoodsImg(StringUtils.hasText(dto.getGoodsImg()) ? dto.getGoodsImg() : "/img/goods-1.svg");
        goods.setGoodsDetail(dto.getGoodsDetail());
        goods.setGoodsPrice(dto.getGoodsPrice());
        goods.setGoodsStock(dto.getGoodsStock());
        goods.setCreateTime(LocalDateTime.now());
        goodsMapper.insert(goods);
        goodsService.evictGoodsCache();
        log.info("管理员新增商品 id={} name={}", goods.getId(), goods.getGoodsName());
        return goods;
    }

    /**
     * 创建秒杀活动：写 DB（双字段库存均初始化为总库存）→ 预热 Redis 库存与缓存
     */
    @Transactional(rollbackFor = Exception.class)
    public MiaoshaGoodsVO createMiaosha(AdminMiaoshaDTO dto) {
        Goods goods = goodsMapper.selectById(dto.getGoodsId());
        if (goods == null) {
            throw new BusinessException(ResultCode.GOODS_NOT_EXIST);
        }
        Long exists = miaoshaGoodsMapper.selectCount(new LambdaQueryWrapper<MiaoshaGoods>()
                .eq(MiaoshaGoods::getGoodsId, dto.getGoodsId()));
        if (exists != null && exists > 0) {
            throw new BusinessException(ResultCode.ACTIVITY_EXISTS);
        }
        if (!dto.getEndDate().isAfter(dto.getStartDate())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "结束时间必须晚于开始时间");
        }
        MiaoshaGoods activity = new MiaoshaGoods();
        activity.setGoodsId(dto.getGoodsId());
        activity.setMiaoshaPrice(dto.getMiaoshaPrice());
        activity.setTotalStock(dto.getStockCount());
        activity.setWithHoldQuantity(dto.getStockCount());
        activity.setRemainQuantity(dto.getStockCount());
        activity.setStartDate(dto.getStartDate());
        activity.setEndDate(dto.getEndDate());
        activity.setCreateTime(LocalDateTime.now());
        miaoshaGoodsMapper.insert(activity);
        // 新活动立即预热：写 Redis 库存、清理旧运行态与展示缓存
        miaoshaService.preheatNewActivity(dto.getGoodsId(), dto.getStockCount());
        log.info("管理员新增秒杀活动 id={} goodsId={} stock={}", activity.getId(), dto.getGoodsId(), dto.getStockCount());
        return miaoshaService.getMiaoshaDetail(dto.getGoodsId());
    }

    @Transactional(rollbackFor = Exception.class)
    public MiaoshaGoodsVO updateMiaosha(Long id, AdminMiaoshaUpdateDTO dto) {
        MiaoshaGoods activity = miaoshaService.requireActivity(id);
        if (dto.getMiaoshaPrice() != null) {
            activity.setMiaoshaPrice(dto.getMiaoshaPrice());
        }
        if (dto.getStartDate() != null) {
            activity.setStartDate(dto.getStartDate());
        }
        if (dto.getEndDate() != null) {
            activity.setEndDate(dto.getEndDate());
        }
        if (!activity.getEndDate().isAfter(activity.getStartDate())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "结束时间必须晚于开始时间");
        }
        miaoshaGoodsMapper.updateById(activity);
        miaoshaService.evictMiaoshaCache();
        log.info("管理员更新秒杀活动 id={} goodsId={}", id, activity.getGoodsId());
        return miaoshaService.getMiaoshaDetail(activity.getGoodsId());
    }

    /**
     * 重置活动（压测/演示用）：清空该商品的历史订单与库存流水 → 重置双字段库存与总库存 → 预热 Redis
     */
    @Transactional(rollbackFor = Exception.class)
    public MiaoshaGoodsVO resetMiaosha(Long id, ResetMiaoshaDTO dto) {
        MiaoshaGoods activity = miaoshaService.requireActivity(id);
        int stock;
        if (dto != null && dto.getStock() != null) {
            stock = dto.getStock();
        } else if (activity.getTotalStock() != null && activity.getTotalStock() > 0) {
            stock = activity.getTotalStock();
        } else {
            stock = activity.getWithHoldQuantity() == null ? 0 : activity.getWithHoldQuantity();
        }
        if (stock < 1) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "库存必须大于 0");
        }
        Long goodsId = activity.getGoodsId();
        orderInfoMapper.delete(new LambdaQueryWrapper<OrderInfo>().eq(OrderInfo::getGoodsId, goodsId));
        miaoshaOrderMapper.delete(new LambdaQueryWrapper<MiaoshaOrder>().eq(MiaoshaOrder::getGoodsId, goodsId));
        stockFlowMapper.delete(new LambdaQueryWrapper<StockFlow>().eq(StockFlow::getGoodsId, goodsId));
        activity.setTotalStock(stock);
        activity.setWithHoldQuantity(stock);
        activity.setRemainQuantity(stock);
        if (dto != null && dto.getStartDate() != null) {
            activity.setStartDate(dto.getStartDate());
        }
        if (dto != null && dto.getEndDate() != null) {
            activity.setEndDate(dto.getEndDate());
        }
        if (!activity.getEndDate().isAfter(activity.getStartDate())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "结束时间必须晚于开始时间");
        }
        miaoshaGoodsMapper.updateById(activity);
        miaoshaService.resetActivityRuntime(goodsId, stock);
        log.info("管理员重置秒杀活动 id={} goodsId={} stock={}（双字段库存与流水已重置）", id, goodsId, stock);
        return miaoshaService.getMiaoshaDetail(goodsId);
    }
}
