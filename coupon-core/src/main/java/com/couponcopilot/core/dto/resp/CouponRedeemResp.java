package com.couponcopilot.core.dto.resp;

/** 受理回执。卡包以消费者提交后的查询结果为准。 */
public record CouponRedeemResp(String msgId, Status status) {
    public enum Status { ACCEPTED, UNKNOWN }
}
