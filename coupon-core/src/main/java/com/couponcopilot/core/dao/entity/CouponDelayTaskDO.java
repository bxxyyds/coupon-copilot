package com.couponcopilot.core.dao.entity;

import java.time.LocalDateTime;

public record CouponDelayTaskDO(String tag, Long businessId, Long shardId, LocalDateTime validEndTime) {
    public static final String TEMPLATE = "tpl-close";
    public static final String USER = "user-expire";

    public static CouponDelayTaskDO template(CouponTemplateDO template) {
        return new CouponDelayTaskDO(TEMPLATE, template.getId(), template.getShopId(), template.getValidEndTime());
    }

    public static CouponDelayTaskDO user(Long couponId, Long userId, LocalDateTime end) {
        return new CouponDelayTaskDO(USER, couponId, userId, end);
    }
}
