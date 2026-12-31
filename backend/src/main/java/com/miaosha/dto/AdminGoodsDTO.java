package com.miaosha.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class AdminGoodsDTO {

    @NotBlank(message = "商品名称不能为空")
    @Size(max = 128, message = "商品名称过长")
    private String goodsName;

    @Size(max = 255, message = "商品标题过长")
    private String goodsTitle;

    @Size(max = 255, message = "图片地址过长")
    private String goodsImg;

    private String goodsDetail;

    @NotNull(message = "商品原价不能为空")
    @DecimalMin(value = "0.01", message = "商品原价必须大于 0")
    private BigDecimal goodsPrice;

    @NotNull(message = "商品库存不能为空")
    @Min(value = 1, message = "商品库存必须大于 0")
    private Integer goodsStock;
}
