package com.couponcopilot.core.mq.model;

public record UserCouponExpireEvent(Long userCouponId, Long userId) {
    public String key() {
        return "user_expire:" + userCouponId;
    }
}
