package com.miaosha.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.Min;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 重置秒杀活动（清空该商品订单与 Redis 运行态，重新设置库存/可选时间），用于演示与压测
 */
@Data
public class ResetMiaoshaDTO {

    @Min(value = 1, message = "库存必须大于 0")
    private Integer stock;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime startDate;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endDate;
}
