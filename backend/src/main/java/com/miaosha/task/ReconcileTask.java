package com.miaosha.task;

import com.miaosha.service.ReconcileService;
import com.miaosha.vo.ReconcileReportVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 定时对账任务：周期校验 Redis 库存 ↔ DB with_hold_quantity（以及双字段 / 订单不变量），
 * 发现不一致时以 DB 为准 repair Redis 并写 REPAIR 流水留痕。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReconcileTask {

    private final ReconcileService reconcileService;

    @Scheduled(fixedDelayString = "${app.miaosha.reconcile-interval-ms:300000}",
            initialDelayString = "${app.miaosha.reconcile-interval-ms:300000}")
    public void scheduledReconcile() {
        List<ReconcileReportVO> reports = reconcileService.reconcile(null, true);
        long abnormal = reports.stream().filter(r -> !r.isConsistent()).count();
        long repaired = reports.stream().filter(ReconcileReportVO::isRepaired).count();
        long stillBad = reports.stream().filter(r -> !r.isFinalConsistent()).count();
        if (abnormal > 0 || stillBad > 0) {
            log.warn("定时对账完成：活动数={} 发现异常={} 已修复={} 修复后仍异常={}",
                    reports.size(), abnormal, repaired, stillBad);
            for (ReconcileReportVO r : reports) {
                if (!r.isConsistent()) {
                    log.warn("  goodsId={} {} => {}", r.getGoodsId(), r.getGoodsName(), r.getMessage());
                }
            }
        } else {
            log.debug("定时对账完成：{} 个活动全部一致", reports.size());
        }
    }
}
