package com.miaosha.mq;

/**
 * 异步下单处理结果：outcome 为处理结论，orderId 为关联订单号（DUPLICATE 时为已有订单号，SOLD_OUT 时为空）
 */
public record OrderProcessResult(ProcessOutcome outcome, Long orderId) {

    public static OrderProcessResult success(Long orderId) {
        return new OrderProcessResult(ProcessOutcome.SUCCESS, orderId);
    }

    public static OrderProcessResult duplicate(Long orderId) {
        return new OrderProcessResult(ProcessOutcome.DUPLICATE, orderId);
    }

    public static OrderProcessResult soldOut() {
        return new OrderProcessResult(ProcessOutcome.SOLD_OUT, null);
    }
}
