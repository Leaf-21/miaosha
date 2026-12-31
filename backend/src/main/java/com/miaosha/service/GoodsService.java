package com.miaosha.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.miaosha.common.BusinessException;
import com.miaosha.common.RedisHelper;
import com.miaosha.common.ResultCode;
import com.miaosha.config.AppProperties;
import com.miaosha.entity.Goods;
import com.miaosha.mapper.GoodsMapper;
import com.miaosha.util.RedisKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class GoodsService {

    private final GoodsMapper goodsMapper;
    private final RedisHelper redisHelper;
    private final AppProperties appProperties;

    public List<Goods> listGoods() {
        List<Goods> cached = redisHelper.getJson(RedisKeys.CACHE_GOODS_LIST, new TypeReference<List<Goods>>() {
        });
        if (cached != null) {
            return cached;
        }
        List<Goods> list = listGoodsFromDb();
        redisHelper.setJson(RedisKeys.CACHE_GOODS_LIST, list, appProperties.getCache().getTtlSeconds());
        return list;
    }

    public Goods getGoodsDetail(Long id) {
        if (id == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR);
        }
        Goods cached = redisHelper.getJson(RedisKeys.cacheGoodsDetail(id), Goods.class);
        if (cached != null) {
            return cached;
        }
        Goods goods = goodsMapper.selectById(id);
        if (goods == null) {
            throw new BusinessException(ResultCode.GOODS_NOT_EXIST);
        }
        redisHelper.setJson(RedisKeys.cacheGoodsDetail(id), goods, appProperties.getCache().getTtlSeconds());
        return goods;
    }

    public List<Goods> listGoodsFromDb() {
        return goodsMapper.selectList(new LambdaQueryWrapper<Goods>().orderByAsc(Goods::getId));
    }

    public void evictGoodsCache() {
        redisHelper.deleteByPattern(RedisKeys.CACHE_GOODS_LIST);
        redisHelper.deleteByPattern(RedisKeys.CACHE_GOODS_DETAIL_PREFIX + "*");
    }
}
