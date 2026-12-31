package com.miaosha.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.miaosha.entity.MiaoshaGoods;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MiaoshaGoodsMapper extends BaseMapper<MiaoshaGoods> {

    /**
     * 数据库乐观扣减库存：只有 stock_count > 0 才会成功，是防超卖的最后一道防线
     */
    @Update("UPDATE miaosha_goods SET stock_count = stock_count - 1 WHERE goods_id = #{goodsId} AND stock_count > 0")
    int reduceStock(@Param("goodsId") Long goodsId);

    /**
     * 回补库存（订单超时取消）
     */
    @Update("UPDATE miaosha_goods SET stock_count = stock_count + 1 WHERE goods_id = #{goodsId}")
    int restoreStock(@Param("goodsId") Long goodsId);
}
