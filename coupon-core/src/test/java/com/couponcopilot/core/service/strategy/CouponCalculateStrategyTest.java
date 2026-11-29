package com.couponcopilot.core.service.strategy;

import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.common.enums.CouponTypeEnum;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CouponCalculateStrategyTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final InstantDiscountStrategy instantStrategy = new InstantDiscountStrategy();
    private final ThresholdDiscountStrategy thresholdStrategy = new ThresholdDiscountStrategy();
    private final PercentageDiscountStrategy percentageStrategy = new PercentageDiscountStrategy();
    private final CouponCalculateStrategyFactory factory = new CouponCalculateStrategyFactory(
            List.of(instantStrategy, thresholdStrategy, percentageStrategy)
    );

    @Test
    void instantStrategyShouldCapAtEligibleAmount() throws Exception {
        JsonNode rule = objectMapper.readTree("{\"maximumDiscountAmount\":15}");

        DiscountEvalResult normal = instantStrategy.calculate(new BigDecimal("100.00"), rule);
        assertTrue(normal.isAvailable());
        assertEquals(new BigDecimal("15.00"), normal.getDiscountAmount());

        DiscountEvalResult capped = instantStrategy.calculate(new BigDecimal("8.00"), rule);
        assertTrue(capped.isAvailable());
        assertEquals(new BigDecimal("8.00"), capped.getDiscountAmount());
    }

    @Test
    void thresholdStrategyShouldReturnGapWhenBelowThreshold() throws Exception {
        JsonNode rule = objectMapper.readTree("{\"termsOfUse\":200,\"maximumDiscountAmount\":30}");

        DiscountEvalResult ok = thresholdStrategy.calculate(new BigDecimal("200.00"), rule);
        assertTrue(ok.isAvailable());
        assertEquals(new BigDecimal("30.00"), ok.getDiscountAmount());

        DiscountEvalResult unmet = thresholdStrategy.calculate(new BigDecimal("165.00"), rule);
        assertFalse(unmet.isAvailable());
        assertEquals(new BigDecimal("35.00"), unmet.getGapAmount());
        assertEquals("未满 200 元门槛，还差 35 元", unmet.getUnavailableReason());
    }

    @Test
    void percentageStrategyShouldCalculateCapAndOptionalThreshold() throws Exception {
        JsonNode rule = objectMapper.readTree("{\"discountRate\":0.85,\"maximumDiscountAmount\":50}");

        DiscountEvalResult normal = percentageStrategy.calculate(new BigDecimal("300.00"), rule);
        assertTrue(normal.isAvailable());
        assertEquals(new BigDecimal("45.00"), normal.getDiscountAmount());

        DiscountEvalResult capped = percentageStrategy.calculate(new BigDecimal("1000.00"), rule);
        assertTrue(capped.isAvailable());
        assertEquals(new BigDecimal("50.00"), capped.getDiscountAmount());

        JsonNode withThreshold = objectMapper.readTree("{\"discountRate\":0.8,\"maximumDiscountAmount\":50,\"termsOfUse\":100}");
        DiscountEvalResult unmet = percentageStrategy.calculate(new BigDecimal("80.00"), withThreshold);
        assertFalse(unmet.isAvailable());
        assertEquals(new BigDecimal("20.00"), unmet.getGapAmount());

        DiscountEvalResult tiny = percentageStrategy.calculate(new BigDecimal("0.01"), rule);
        assertFalse(tiny.isAvailable());
    }

    @Test
    void factoryShouldResolveAllCouponTypes() {
        assertEquals(instantStrategy, factory.getStrategy(CouponTypeEnum.INSTANT_DISCOUNT));
        assertEquals(thresholdStrategy, factory.getStrategy(CouponTypeEnum.THRESHOLD_DISCOUNT));
        assertEquals(percentageStrategy, factory.getStrategy(CouponTypeEnum.PERCENTAGE_DISCOUNT));
        assertThrows(ServiceException.class, () -> factory.getStrategy(null));
    }
}
