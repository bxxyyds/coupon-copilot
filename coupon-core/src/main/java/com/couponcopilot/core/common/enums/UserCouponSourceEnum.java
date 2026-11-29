package com.couponcopilot.core.common.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 用户优惠券领取来源枚举。
 */
@Getter
@RequiredArgsConstructor
public enum UserCouponSourceEnum {

    ACTIVE_REDEEM(0, "主动领券"),
    BULK_DISTRIBUTE(1, "批量发券");

    private final Integer code;
    private final String desc;

    public static UserCouponSourceEnum of(Integer code) {
        if (code == null) {
            return null;
        }
        for (UserCouponSourceEnum value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        return null;
    }
}
