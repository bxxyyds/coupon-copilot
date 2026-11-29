package com.couponcopilot.core.service.strategy;

import lombok.Builder;
import lombok.Getter;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 单券优惠计算结果。
 */
@Getter
@Builder
public class DiscountEvalResult {

    private final boolean available;
    private final BigDecimal discountAmount;
    private final BigDecimal gapAmount;
    private final String unavailableReason;

    public static DiscountEvalResult available(BigDecimal discountAmount) {
        return DiscountEvalResult.builder()
                .available(true)
                .discountAmount(discountAmount.setScale(2, RoundingMode.HALF_UP))
                .build();
    }

    public static DiscountEvalResult unavailable(BigDecimal gapAmount, String reason) {
        return DiscountEvalResult.builder()
                .available(false)
                .discountAmount(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP))
                .gapAmount(gapAmount != null ? gapAmount.setScale(2, RoundingMode.HALF_UP) : null)
                .unavailableReason(reason)
                .build();
    }
}
