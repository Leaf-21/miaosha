package com.miaosha.task;

import com.miaosha.service.MiaoshaService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 启动预热：在演示数据初始化之后，把库存写入 Redis 并预热列表/详情缓存
 */
@Slf4j
@Component
@Order(2)
@RequiredArgsConstructor
public class StockPreheatRunner implements ApplicationRunner {

    private final MiaoshaService miaoshaService;

    @Override
    public void run(ApplicationArguments args) {
        miaoshaService.warmUp();
    }
}
