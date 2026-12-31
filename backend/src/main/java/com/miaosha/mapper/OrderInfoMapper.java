package com.miaosha.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.miaosha.entity.OrderInfo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

@Mapper
public interface OrderInfoMapper extends BaseMapper<OrderInfo> {

    /**
     * 仅未支付订单可取消（状态 0 -> 2），返回受影响行数用于并发幂等判断
     */
    @Update("UPDATE order_info SET status = 2 WHERE id = #{orderId} AND status = 0")
    int cancelIfUnpaid(@Param("orderId") Long orderId);

    /**
     * 仅未支付订单可支付（状态 0 -> 1）
     */
    @Update("UPDATE order_info SET status = 1, pay_date = #{payDate} WHERE id = #{orderId} AND status = 0")
    int payIfUnpaid(@Param("orderId") Long orderId, @Param("payDate") LocalDateTime payDate);
}
