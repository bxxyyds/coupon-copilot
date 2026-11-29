package com.couponcopilot.core.common.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 用户优惠券状态枚举。
 */
@Getter
@RequiredArgsConstructor
public enum UserCouponStatusEnum {

    UNUSED(0, "未使用"),
    LOCKED(1, "锁定中"),
    USED(2, "已使用"),
    EXPIRED(3, "已过期"),
    REVOKED(4, "已撤回");

    private final Integer code;
    private final String desc;

    public static UserCouponStatusEnum of(Integer code) {
        if (code == null) {
            return null;
        }
        for (UserCouponStatusEnum value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        return null;
    }
}
