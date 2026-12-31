package com.miaosha.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.miaosha.entity.MiaoshaGoods;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface MiaoshaGoodsMapper extends BaseMapper<MiaoshaGoods> {

    /**
     * 预扣库存条件扣减（第四层闸门）：仅剩 with_hold_quantity > 0 时才会成功，影响行数 0 视为未抢到（非异常）。
     */
    @Update("UPDATE miaosha_goods SET with_hold_quantity = with_hold_quantity - 1 "
            + "WHERE goods_id = #{goodsId} AND with_hold_quantity > 0")
    int reduceHold(@Param("goodsId") Long goodsId);

    /**
     * 释放预扣（订单超时取消）：with_hold_quantity + 1，对应 Redis 库存回补。
     */
    @Update("UPDATE miaosha_goods SET with_hold_quantity = with_hold_quantity + 1 WHERE goods_id = #{goodsId}")
    int releaseHold(@Param("goodsId") Long goodsId);

    /**
     * 支付成交：实际剩余库存 remain_quantity 条件扣减，仅 remain_quantity > 0 时成功。
     */
    @Update("UPDATE miaosha_goods SET remain_quantity = remain_quantity - 1 "
            + "WHERE goods_id = #{goodsId} AND remain_quantity > 0")
    int reduceRemain(@Param("goodsId") Long goodsId);

    /**
     * 已支付订单取消 / 退款时回写实际剩余库存（预留能力，当前订单状态机未包含退款）。
     */
    @Update("UPDATE miaosha_goods SET remain_quantity = remain_quantity + 1 WHERE goods_id = #{goodsId}")
    int restoreRemain(@Param("goodsId") Long goodsId);
}
