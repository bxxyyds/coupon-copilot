package com.couponcopilot.core.service;

import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.exception.ClientException;
import com.couponcopilot.core.dao.entity.CouponTemplateDO;
import com.couponcopilot.core.dao.entity.UserCouponDO;
import com.couponcopilot.core.dao.mapper.CouponTemplateMapper;
import com.couponcopilot.core.dao.mapper.UserCouponMapper;
import com.couponcopilot.core.dto.req.CartItemReq;
import com.couponcopilot.core.dto.req.CouponCalculateReq;
import com.couponcopilot.core.dto.resp.CouponCalculateResp;
import com.couponcopilot.core.service.impl.CouponSettlementServiceImpl;
import com.couponcopilot.core.service.strategy.CouponCalculateStrategyFactory;
import com.couponcopilot.core.service.strategy.InstantDiscountStrategy;
import com.couponcopilot.core.service.strategy.PercentageDiscountStrategy;
import com.couponcopilot.core.service.strategy.ThresholdDiscountStrategy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CouponSettlementServiceImplTest {

    @Mock
    private UserCouponMapper userCouponMapper;

    @Mock
    private CouponTemplateMapper couponTemplateMapper;

    private CouponSettlementServiceImpl service;

    @BeforeEach
    void setUp() {
        CouponCalculateStrategyFactory factory = new CouponCalculateStrategyFactory(List.of(
                new InstantDiscountStrategy(),
                new ThresholdDiscountStrategy(),
                new PercentageDiscountStrategy()
        ));
        service = new CouponSettlementServiceImpl(userCouponMapper, couponTemplateMapper, factory, new ObjectMapper());
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void shouldRankAvailableCouponsAndExplainUnavailableOnes() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        LocalDateTime now = LocalDateTime.now();

        UserCouponDO ucInstant = userCoupon(1L, 1001L, 101L, now.minusDays(1), now.plusDays(10));
        UserCouponDO ucThresholdLate = userCoupon(2L, 1001L, 102L, now.minusDays(1), now.plusDays(20));
        UserCouponDO ucThresholdSoon = userCoupon(3L, 1001L, 102L, now.minusDays(1), now.plusDays(2));
        UserCouponDO ucPercentage = userCoupon(4L, 1001L, 103L, now.minusDays(1), now.plusDays(10));
        UserCouponDO ucSpecificGoods = userCoupon(5L, 1001L, 104L, now.minusDays(1), now.plusDays(10));
        UserCouponDO ucExpired = userCoupon(6L, 1001L, 101L, now.minusDays(10), now.minusMinutes(1));

        when(userCouponMapper.selectList(any())).thenReturn(List.of(
                ucInstant, ucThresholdLate, ucThresholdSoon, ucPercentage, ucSpecificGoods, ucExpired
        ));

        CouponTemplateDO tplInstant = template(101L, 1001L, "立减15元", 0, 1, null, "{\"maximumDiscountAmount\":15}");
        CouponTemplateDO tplThreshold = template(102L, 1001L, "满200减30", 1, 1, null, "{\"termsOfUse\":200,\"maximumDiscountAmount\":30}");
        CouponTemplateDO tplPercentage = template(103L, 1001L, "85折封顶50", 2, 1, null, "{\"discountRate\":0.85,\"maximumDiscountAmount\":50}");
        CouponTemplateDO tplSpecific = template(104L, 1001L, "VIP专享满500减100", 1, 0, "SKU-VIP", "{\"termsOfUse\":500,\"maximumDiscountAmount\":100}");
        when(couponTemplateMapper.selectList(any())).thenReturn(List.of(tplInstant, tplThreshold, tplPercentage, tplSpecific));

        CouponCalculateReq req = new CouponCalculateReq();
        req.setShopId(1001L);
        req.setItems(List.of(CartItemReq.builder()
                .goodsCode("SKU-001")
                .unitPrice(new BigDecimal("150.00"))
                .quantity(2)
                .build()));

        CouponCalculateResp resp = service.calculateBestCoupon(req);

        assertEquals(new BigDecimal("300.00"), resp.getOriginalAmount());
        assertNotNull(resp.getBestCoupon());
        assertEquals(4L, resp.getBestCoupon().getUserCouponId());
        assertEquals(new BigDecimal("45.00"), resp.getBestCoupon().getDiscountAmount());
        assertEquals(new BigDecimal("255.00"), resp.getBestCoupon().getPayAmount());
        assertTrue(resp.getBestCoupon().getRecommended());

        // 可用券顺序：85折(45) -> 满200减30临期(3L) -> 满200减30远期(2L) -> 立减(15)
        assertEquals(4, resp.getAvailable().size());
        assertEquals(List.of(4L, 3L, 2L, 1L), resp.getAvailable().stream().map(i -> i.getUserCouponId()).toList());

        assertEquals(2, resp.getUnavailable().size());
        assertEquals("仅限指定商品（SKU-VIP）使用", resp.getUnavailable().get(0).getUnavailableReason());
        assertEquals("优惠券已过期", resp.getUnavailable().get(1).getUnavailableReason());
    }

    @Test
    void shouldEvaluateSpecificGoodsOnlyAgainstMatchingItemSubtotal() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        LocalDateTime now = LocalDateTime.now();

        UserCouponDO ucSpecific = userCoupon(10L, 1001L, 105L, now.minusDays(1), now.plusDays(10));
        when(userCouponMapper.selectList(any())).thenReturn(List.of(ucSpecific));
        when(couponTemplateMapper.selectList(any())).thenReturn(List.of(
                template(105L, 1001L, "SKU-A满150减20", 1, 0, "SKU-A", "{\"termsOfUse\":150,\"maximumDiscountAmount\":20}")
        ));

        CouponCalculateReq req = new CouponCalculateReq();
        req.setItems(List.of(
                CartItemReq.builder().goodsCode("SKU-A").unitPrice(new BigDecimal("100.00")).quantity(1).build(),
                CartItemReq.builder().goodsCode("SKU-B").unitPrice(new BigDecimal("200.00")).quantity(1).build()
        ));

        CouponCalculateResp resp = service.calculateBestCoupon(req);

        assertEquals(new BigDecimal("300.00"), resp.getOriginalAmount());
        assertNull(resp.getBestCoupon());
        assertTrue(resp.getAvailable().isEmpty());
        assertEquals(1, resp.getUnavailable().size());
        assertEquals(new BigDecimal("100.00"), resp.getUnavailable().get(0).getEligibleAmount());
        assertEquals(new BigDecimal("50.00"), resp.getUnavailable().get(0).getGapAmount());
        assertEquals("未满 150 元门槛，还差 50 元", resp.getUnavailable().get(0).getUnavailableReason());
    }

    @Test
    void shouldHandleShopFilterWithPlatformCouponAllowed() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        LocalDateTime now = LocalDateTime.now();

        UserCouponDO ucShop1001 = userCoupon(1L, 1001L, 201L, now.minusDays(1), now.plusDays(5));
        UserCouponDO ucPlatform = userCoupon(2L, 0L, 202L, now.minusDays(1), now.plusDays(5));
        UserCouponDO ucShop1002 = userCoupon(3L, 1002L, 203L, now.minusDays(1), now.plusDays(5));
        when(userCouponMapper.selectList(any())).thenReturn(List.of(ucShop1001, ucPlatform, ucShop1002));

        when(couponTemplateMapper.selectList(any())).thenReturn(
                List.of(template(201L, 1001L, "1001店券", 0, 1, null, "{\"maximumDiscountAmount\":10}")),
                List.of(template(202L, 0L, "平台券", 0, 1, null, "{\"maximumDiscountAmount\":20}")),
                List.of(template(203L, 1002L, "1002店券", 0, 1, null, "{\"maximumDiscountAmount\":30}"))
        );

        CouponCalculateReq req = new CouponCalculateReq();
        req.setShopId(1001L);
        req.setItems(List.of(CartItemReq.builder().goodsCode("SKU-1").unitPrice(new BigDecimal("100.00")).quantity(1).build()));

        CouponCalculateResp resp = service.calculateBestCoupon(req);

        assertEquals(2, resp.getAvailable().size());
        assertEquals(2L, resp.getBestCoupon().getUserCouponId());
        assertEquals(1, resp.getUnavailable().size());
        assertEquals("仅限店铺 1002 使用", resp.getUnavailable().get(0).getUnavailableReason());
    }

    @Test
    void shouldReturnEmptyResultWhenWalletEmptyAndRejectMerchant() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        when(userCouponMapper.selectList(any())).thenReturn(Collections.emptyList());

        CouponCalculateReq req = new CouponCalculateReq();
        req.setItems(List.of(CartItemReq.builder().goodsCode("SKU-1").unitPrice(new BigDecimal("50.00")).quantity(2).build()));

        CouponCalculateResp resp = service.calculateBestCoupon(req);
        assertEquals(new BigDecimal("100.00"), resp.getOriginalAmount());
        assertNull(resp.getBestCoupon());
        assertTrue(resp.getAvailable().isEmpty());
        assertTrue(resp.getUnavailable().isEmpty());

        UserContext.set(UserInfo.builder().role(UserRole.MERCHANT).userId(9001L).shopId(1001L).build());
        assertThrows(ClientException.class, () -> service.calculateBestCoupon(req));
    }

    private static UserCouponDO userCoupon(Long id, Long shopId, Long templateId,
                                           LocalDateTime start, LocalDateTime end) {
        return UserCouponDO.builder()
                .id(id)
                .userId(2001L)
                .shopId(shopId)
                .couponTemplateId(templateId)
                .receiveCount(1)
                .validStartTime(start)
                .validEndTime(end)
                .source(0)
                .status(0)
                .build();
    }

    private static CouponTemplateDO template(Long id, Long shopId, String name, int type, int target,
                                             String goodsCode, String consumeRule) {
        return CouponTemplateDO.builder()
                .id(id)
                .shopId(shopId)
                .name(name)
                .type(type)
                .target(target)
                .goodsCode(goodsCode)
                .consumeRule(consumeRule)
                .status(0)
                .build();
    }
}
