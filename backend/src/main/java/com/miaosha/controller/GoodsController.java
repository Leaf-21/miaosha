package com.miaosha.controller;

import com.miaosha.common.Result;
import com.miaosha.entity.Goods;
import com.miaosha.service.GoodsService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/goods")
@RequiredArgsConstructor
public class GoodsController {

    private final GoodsService goodsService;

    @GetMapping("/list")
    public Result<List<Goods>> list() {
        return Result.ok(goodsService.listGoods());
    }

    @GetMapping("/detail/{id}")
    public Result<Goods> detail(@PathVariable Long id) {
        return Result.ok(goodsService.getGoodsDetail(id));
    }
}
