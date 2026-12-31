package com.miaosha.controller;

import com.miaosha.annotation.AccessLimit;
import com.miaosha.common.Result;
import com.miaosha.common.UserContext;
import com.miaosha.dto.MiaoshaDTO;
import com.miaosha.dto.PathDTO;
import com.miaosha.service.MiaoshaService;
import com.miaosha.vo.CaptchaVO;
import com.miaosha.vo.MiaoshaGoodsVO;
import com.miaosha.vo.MiaoshaResultVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/miaosha")
@RequiredArgsConstructor
public class MiaoshaController {

    private final MiaoshaService miaoshaService;

    @GetMapping("/list")
    public Result<List<MiaoshaGoodsVO>> list() {
        return Result.ok(miaoshaService.listMiaoshaGoods());
    }

    @GetMapping("/detail/{goodsId}")
    public Result<MiaoshaGoodsVO> detail(@PathVariable Long goodsId) {
        return Result.ok(miaoshaService.getMiaoshaDetail(goodsId));
    }

    @AccessLimit(seconds = 5, maxCount = 20, needLogin = false)
    @GetMapping("/captcha")
    public Result<CaptchaVO> captcha(@RequestParam Long goodsId) {
        return Result.ok(miaoshaService.getCaptcha(goodsId));
    }

    /**
     * 校验验证码并获取随机秒杀地址（隐藏秒杀地址）
     */
    @AccessLimit(seconds = 5, maxCount = 10)
    @PostMapping("/path")
    public Result<String> path(@Valid @RequestBody PathDTO dto) {
        return Result.ok(miaoshaService.getMiaoshaPath(UserContext.require().getId(), dto));
    }

    /**
     * 秒杀下单：Redis 预减库存成功后返回“排队中”，由异步消费者落库
     */
    @AccessLimit(seconds = 5, maxCount = 10)
    @PostMapping("/{path}/do_miaosha")
    public Result<Void> doMiaosha(@PathVariable String path, @Valid @RequestBody MiaoshaDTO dto) {
        miaoshaService.doMiaosha(UserContext.require().getId(), path, dto.getGoodsId());
        return Result.ok();
    }

    /**
     * 轮询秒杀结果：status 0-排队中 1-成功 2-失败
     */
    @AccessLimit(seconds = 5, maxCount = 60)
    @GetMapping("/result")
    public Result<MiaoshaResultVO> result(@RequestParam Long goodsId) {
        return Result.ok(miaoshaService.getMiaoshaResult(UserContext.require().getId(), goodsId));
    }
}
