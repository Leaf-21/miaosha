package com.miaosha.controller;

import com.miaosha.common.Result;
import com.miaosha.dto.AdminGoodsDTO;
import com.miaosha.dto.AdminMiaoshaDTO;
import com.miaosha.dto.AdminMiaoshaUpdateDTO;
import com.miaosha.dto.ReconcileDTO;
import com.miaosha.dto.ResetMiaoshaDTO;
import com.miaosha.entity.Goods;
import com.miaosha.service.AdminService;
import com.miaosha.service.MiaoshaService;
import com.miaosha.service.ReconcileService;
import com.miaosha.vo.MiaoshaGoodsVO;
import com.miaosha.vo.ReconcileReportVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理端接口：需要登录且 role=1（由 AuthInterceptor 校验）
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

    private final AdminService adminService;
    private final MiaoshaService miaoshaService;
    private final ReconcileService reconcileService;

    @PostMapping("/goods")
    public Result<Goods> createGoods(@Valid @RequestBody AdminGoodsDTO dto) {
        return Result.ok(adminService.createGoods(dto));
    }

    @GetMapping("/miaosha/list")
    public Result<List<MiaoshaGoodsVO>> listMiaosha() {
        return Result.ok(miaoshaService.listMiaoshaGoods());
    }

    @PostMapping("/miaosha")
    public Result<MiaoshaGoodsVO> createMiaosha(@Valid @RequestBody AdminMiaoshaDTO dto) {
        return Result.ok(adminService.createMiaosha(dto));
    }

    @PutMapping("/miaosha/{id}")
    public Result<MiaoshaGoodsVO> updateMiaosha(@PathVariable Long id, @Valid @RequestBody AdminMiaoshaUpdateDTO dto) {
        return Result.ok(adminService.updateMiaosha(id, dto));
    }

    /**
     * 重置活动库存与订单（压测/演示用）：body 可省略或有选择地传 stock / startDate / endDate
     */
    @PostMapping("/miaosha/{id}/reset")
    public Result<MiaoshaGoodsVO> resetMiaosha(@PathVariable Long id,
                                               @RequestBody(required = false) ResetMiaoshaDTO dto) {
        return Result.ok(adminService.resetMiaosha(id, dto));
    }

    /**
     * 手动触发一次库存对账（Redis ↔ DB）：body 可传 {goodsId} 指定商品，省略则对账全部活动；
     * 发现不一致时以 DB 为准 repair Redis 并写 REPAIR 流水，返回差异报告。
     */
    @PostMapping("/reconcile")
    public Result<List<ReconcileReportVO>> reconcile(@RequestBody(required = false) ReconcileDTO dto) {
        Long goodsId = dto == null ? null : dto.getGoodsId();
        return Result.ok(reconcileService.reconcile(goodsId, true));
    }
}
