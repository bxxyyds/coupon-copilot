package com.couponcopilot.core.mq.model;

public record CouponTemplateCloseEvent(Long templateId, Long shopId) {
    public String key() {
        return "tpl_close:" + templateId;
    }
}
