package com.couponcopilot.core.service.strategy;

import com.couponcopilot.core.common.enums.CouponTypeEnum;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 立减券（type=0）算价策略。
 */
@Component
public class InstantDiscountStrategy implements CouponCalculateStrategy {

    @Override
    public CouponTypeEnum supportedType() {
        return CouponTypeEnum.INSTANT_DISCOUNT;
    }

    @Override
    public DiscountEvalResult calculate(BigDecimal eligibleAmount, JsonNode consumeRule) {
        BigDecimal maxDiscount = CouponCalculateStrategy.readDecimal(consumeRule, "maximumDiscountAmount");
        if (maxDiscount == null || maxDiscount.compareTo(BigDecimal.ZERO) <= 0) {
            return DiscountEvalResult.unavailable(null, "优惠券规则配置异常");
        }
        if (eligibleAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return DiscountEvalResult.unavailable(null, "适用商品金额为 0");
        }
        // 优惠额不超过适用商品小计，防止实付金额出现负数
        BigDecimal discount = maxDiscount.min(eligibleAmount).setScale(2, RoundingMode.HALF_UP);
        return DiscountEvalResult.available(discount);
    }
}
