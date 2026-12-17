package com.couponcopilot.core.job;

import com.couponcopilot.core.dao.entity.CouponDelayTaskDO;
import com.couponcopilot.core.dao.mapper.CouponDelayTaskMapper;
import com.couponcopilot.core.service.CouponDelayService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

@RequiredArgsConstructor
public class CouponDelayScanJob {
    private final CouponDelayTaskMapper tasks;
    private final CouponDelayService service;
    private final Clock clock;
    // 单轮达到上限时，保留当天的扫描边界，下一轮继续处理积压。
    private volatile LocalDateTime backlogUntil;

    @Scheduled(cron = "${coupon.rocketmq.delay-scan-cron:0 0 2 * * *}", zone = "Asia/Shanghai")
    public void daily() {
        backlogUntil = service.windowEnd();
        recover();
    }

    // 处理提交后宕机、投递超时等情况，避免短效券一直等到次日。
    @Scheduled(fixedDelay = 30000, initialDelay = 30000)
    public void recover() {
        LocalDateTime until = backlogUntil;
        if (until == null) {
            LocalDateTime near = LocalDateTime.now(clock).plusMinutes(1);
            LocalDateTime window = service.windowEnd();
            until = near.isBefore(window) ? near : window;
        }
        // 已抢占的记录自然退出候选集，无需 OFFSET。限制单轮工作量，避免故障时空转。
        for (int page = 0; page < 10; page++) {
            List<CouponDelayTaskDO> batch = tasks.pending(until);
            batch.forEach(service::dispatch);
            if (batch.size() < 100) {
                backlogUntil = null;
                return;
            }
        }
    }
}
