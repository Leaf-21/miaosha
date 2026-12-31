package com.miaosha.controller;

import com.miaosha.annotation.AccessLimit;
import com.miaosha.common.Result;
import com.miaosha.common.UserContext;
import com.miaosha.dto.PayDTO;
import com.miaosha.service.OrderService;
import com.miaosha.vo.OrderVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/order")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    @GetMapping("/list")
    public Result<List<OrderVO>> list() {
        return Result.ok(orderService.listOrders(UserContext.require().getId()));
    }

    @GetMapping("/detail/{orderId}")
    public Result<OrderVO> detail(@PathVariable Long orderId) {
        return Result.ok(orderService.getOrderDetail(UserContext.require().getId(), orderId));
    }

    @AccessLimit(seconds = 5, maxCount = 10)
    @PostMapping("/pay")
    public Result<OrderVO> pay(@Valid @RequestBody PayDTO dto) {
        return Result.ok(orderService.payOrder(UserContext.require().getId(), dto.getOrderId()));
    }
}
