package com.couponcopilot.core.common.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 优惠券结算单状态枚举。
 */
@Getter
@RequiredArgsConstructor
public enum SettlementStatusEnum {

    LOCKED(0, "锁定中"),
    VERIFIED(1, "已核销"),
    REFUNDED(2, "已退款");

    private final Integer code;
    private final String desc;

    public static SettlementStatusEnum of(Integer code) {
        if (code == null) {
            return null;
        }
        for (SettlementStatusEnum value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        return null;
    }
}
