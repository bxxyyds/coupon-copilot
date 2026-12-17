package com.couponcopilot.core.service;

import com.couponcopilot.core.config.RocketMqProperties;
import com.couponcopilot.core.dao.entity.CouponDelayTaskDO;
import com.couponcopilot.core.dao.mapper.CouponDelayTaskMapper;
import com.couponcopilot.core.mq.consumer.CouponDelayMessageHandler;
import com.couponcopilot.core.mq.model.CouponTemplateCloseEvent;
import com.couponcopilot.core.mq.model.UserCouponExpireEvent;
import com.couponcopilot.core.mq.producer.CouponTemplateCloseProducer;
import com.couponcopilot.core.mq.producer.UserCouponExpireProducer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;

@Slf4j
@RequiredArgsConstructor
public class CouponDelayService {
    private final CouponDelayTaskMapper tasks;
    private final CouponTemplateCloseProducer templates;
    private final UserCouponExpireProducer users;
    private final CouponDelayMessageHandler handler;
    private final RocketMqProperties properties;
    private final Clock clock;

    public LocalDateTime windowEnd() {
        // 给客户端与 Broker 之间的时钟差留出余量。
        return LocalDateTime.now(clock).plusSeconds(properties.delayWindowSeconds() - 5);
    }

    /** 业务已经提交。投递异常由任务表恢复，不能让调用方误以为业务写入失败。 */
    public void dispatch(CouponDelayTaskDO task) {
        if (task.validEndTime().isAfter(windowEnd())) return;
        String token = UUID.randomUUID().toString();
        try {
            if (tasks.claim(task, token) != 1) return;
            long due = task.validEndTime().atZone(clock.getZone()).toInstant().toEpochMilli();
            boolean overdue = due <= clock.millis();
            switch (task.tag()) {
                case CouponDelayTaskDO.TEMPLATE -> {
                    var event = new CouponTemplateCloseEvent(task.businessId(), task.shardId());
                    if (overdue) handler.close(event.key(), event);
                    else templates.schedule(event, due);
                }
                case CouponDelayTaskDO.USER -> {
                    var event = new UserCouponExpireEvent(task.businessId(), task.shardId());
                    if (overdue) handler.expire(event.key(), event);
                    else users.schedule(event, due);
                }
                default -> throw new IllegalArgumentException("未知定时任务类型");
            }
            if (tasks.sent(task, token) != 1) {
                log.warn("Delay task claim changed, tag={}, id={}", task.tag(), task.businessId());
            }
        } catch (RuntimeException ex) {
            log.error("Delay dispatch pending retry, tag={}, id={}", task.tag(), task.businessId(), ex);
        }
    }
}
