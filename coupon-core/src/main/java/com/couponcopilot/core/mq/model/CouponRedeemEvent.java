package com.couponcopilot.core.mq.model;

import java.time.LocalDateTime;

/** 预分配用户券 ID，重投沿用同一 ID 和领取时间。 */
public record CouponRedeemEvent(Long msgId, Long userId, Long shopId, Long templateId,
                                int receiveCount, LocalDateTime receiveTime,
                                LocalDateTime validStartTime, LocalDateTime validEndTime) {
}
