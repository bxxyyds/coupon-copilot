package com.couponcopilot.core.service.strategy;

import com.couponcopilot.core.common.enums.CouponTypeEnum;
import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;

/**
 * 优惠券算价策略接口，按券类型解耦不同计算规则。
 */
public interface CouponCalculateStrategy {

    /**
     * 当前策略支持的优惠券类型。
     */
    CouponTypeEnum supportedType();

    /**
     * 根据适用商品金额与消费规则计算优惠结果。
     */
    DiscountEvalResult calculate(BigDecimal eligibleAmount, JsonNode consumeRule);

    static BigDecimal readDecimal(JsonNode root, String fieldName) {
        if (root == null) {
            return null;
        }
        JsonNode node = root.get(fieldName);
        return node != null && node.isNumber() ? node.decimalValue() : null;
    }

    static String formatAmount(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
