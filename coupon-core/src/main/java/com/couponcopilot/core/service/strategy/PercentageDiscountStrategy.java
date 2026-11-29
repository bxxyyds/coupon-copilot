package com.couponcopilot.core.service.strategy;

import com.couponcopilot.core.common.enums.CouponTypeEnum;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 折扣券（type=2）算价策略。
 */
@Component
public class PercentageDiscountStrategy implements CouponCalculateStrategy {

    @Override
    public CouponTypeEnum supportedType() {
        return CouponTypeEnum.PERCENTAGE_DISCOUNT;
    }

    @Override
    public DiscountEvalResult calculate(BigDecimal eligibleAmount, JsonNode consumeRule) {
        BigDecimal discountRate = CouponCalculateStrategy.readDecimal(consumeRule, "discountRate");
        BigDecimal maxDiscount = CouponCalculateStrategy.readDecimal(consumeRule, "maximumDiscountAmount");
        if (discountRate == null || discountRate.compareTo(BigDecimal.ZERO) <= 0
                || discountRate.compareTo(BigDecimal.ONE) >= 0
                || maxDiscount == null || maxDiscount.compareTo(BigDecimal.ZERO) <= 0) {
            return DiscountEvalResult.unavailable(null, "优惠券规则配置异常");
        }
        BigDecimal termsOfUse = CouponCalculateStrategy.readDecimal(consumeRule, "termsOfUse");
        if (termsOfUse != null && termsOfUse.compareTo(BigDecimal.ZERO) > 0
                && eligibleAmount.compareTo(termsOfUse) < 0) {
            BigDecimal gap = termsOfUse.subtract(eligibleAmount).setScale(2, RoundingMode.HALF_UP);
            String reason = String.format("未满 %s 元门槛，还差 %s 元",
                    CouponCalculateStrategy.formatAmount(termsOfUse),
                    CouponCalculateStrategy.formatAmount(gap));
            return DiscountEvalResult.unavailable(gap, reason);
        }
        BigDecimal rawDiscount = eligibleAmount.multiply(BigDecimal.ONE.subtract(discountRate))
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal discount = rawDiscount.min(maxDiscount).min(eligibleAmount).setScale(2, RoundingMode.HALF_UP);
        if (discount.compareTo(BigDecimal.ZERO) <= 0) {
            return DiscountEvalResult.unavailable(null, "当前商品金额过低，暂无法产生优惠");
        }
        return DiscountEvalResult.available(discount);
    }
}
