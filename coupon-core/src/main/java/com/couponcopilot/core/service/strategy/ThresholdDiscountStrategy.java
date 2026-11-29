package com.couponcopilot.core.service.strategy;

import com.couponcopilot.core.common.enums.CouponTypeEnum;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 满减券（type=1）算价策略。
 */
@Component
public class ThresholdDiscountStrategy implements CouponCalculateStrategy {

    @Override
    public CouponTypeEnum supportedType() {
        return CouponTypeEnum.THRESHOLD_DISCOUNT;
    }

    @Override
    public DiscountEvalResult calculate(BigDecimal eligibleAmount, JsonNode consumeRule) {
        BigDecimal termsOfUse = CouponCalculateStrategy.readDecimal(consumeRule, "termsOfUse");
        BigDecimal maxDiscount = CouponCalculateStrategy.readDecimal(consumeRule, "maximumDiscountAmount");
        if (termsOfUse == null || termsOfUse.compareTo(BigDecimal.ZERO) <= 0
                || maxDiscount == null || maxDiscount.compareTo(BigDecimal.ZERO) <= 0) {
            return DiscountEvalResult.unavailable(null, "优惠券规则配置异常");
        }
        if (eligibleAmount.compareTo(termsOfUse) < 0) {
            BigDecimal gap = termsOfUse.subtract(eligibleAmount).setScale(2, RoundingMode.HALF_UP);
            String reason = String.format("未满 %s 元门槛，还差 %s 元",
                    CouponCalculateStrategy.formatAmount(termsOfUse),
                    CouponCalculateStrategy.formatAmount(gap));
            return DiscountEvalResult.unavailable(gap, reason);
        }
        BigDecimal discount = maxDiscount.min(eligibleAmount).setScale(2, RoundingMode.HALF_UP);
        return DiscountEvalResult.available(discount);
    }
}
