package com.couponcopilot.core.service;

import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.errorcode.BaseErrorCode;
import com.couponcopilot.common.exception.ClientException;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.dao.entity.CouponSettlementDO;
import com.couponcopilot.core.dao.entity.CouponTemplateDO;
import com.couponcopilot.core.dao.entity.UserCouponDO;
import com.couponcopilot.core.dao.mapper.CouponSettlementMapper;
import com.couponcopilot.core.dao.mapper.CouponTemplateMapper;
import com.couponcopilot.core.dao.mapper.UserCouponMapper;
import com.couponcopilot.core.dto.req.CartItemReq;
import com.couponcopilot.core.dto.req.CouponCalculateReq;
import com.couponcopilot.core.dto.req.CouponLockReq;
import com.couponcopilot.core.dto.req.CouponSettlementOrderReq;
import com.couponcopilot.core.dto.resp.CouponCalculateResp;
import com.couponcopilot.core.dto.resp.CouponSettlementResp;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CouponSettlementServiceImplTest {

    @Mock
    private UserCouponMapper userCouponMapper;

    @Mock
    private CouponTemplateMapper couponTemplateMapper;

    @Mock
    private CouponSettlementMapper couponSettlementMapper;

    private CouponSettlementServiceImpl service;

    @BeforeEach
    void setUp() {
        CouponCalculateStrategyFactory factory = new CouponCalculateStrategyFactory(List.of(
                new InstantDiscountStrategy(),
                new ThresholdDiscountStrategy(),
                new PercentageDiscountStrategy()
        ));
        TransactionTemplate directTxTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) throws TransactionException {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };
        service = new CouponSettlementServiceImpl(
                userCouponMapper,
                couponTemplateMapper,
                couponSettlementMapper,
                directTxTemplate,
                factory,
                new ObjectMapper()
        );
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

    @Test
    void shouldLockCouponAndCreateSettlementSuccessfully() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        LocalDateTime now = LocalDateTime.now();
        UserCouponDO uc = userCoupon(1L, 1001L, 102L, now.minusDays(1), now.plusDays(10));
        CouponTemplateDO tpl = template(102L, 1001L, "满200减30", 1, 1, null,
                "{\"termsOfUse\":200,\"maximumDiscountAmount\":30}");

        when(userCouponMapper.selectOne(any())).thenReturn(uc);
        when(couponTemplateMapper.selectOne(any())).thenReturn(tpl);
        when(userCouponMapper.lockCoupon(2001L, 1L)).thenReturn(1);
        when(couponSettlementMapper.insert(any(CouponSettlementDO.class))).thenAnswer(invocation -> {
            CouponSettlementDO arg = invocation.getArgument(0);
            arg.setId(90001L);
            return 1;
        });

        CouponLockReq req = new CouponLockReq();
        req.setOrderId("ORD-001");
        req.setUserCouponId(1L);
        req.setShopId(1001L);
        req.setItems(List.of(CartItemReq.builder().goodsCode("SKU-1").unitPrice(new BigDecimal("200.00")).quantity(1).build()));

        CouponSettlementResp resp = service.lockCoupon(req);

        ArgumentCaptor<CouponSettlementDO> captor = ArgumentCaptor.forClass(CouponSettlementDO.class);
        verify(couponSettlementMapper).insert(captor.capture());
        CouponSettlementDO saved = captor.getValue();
        assertEquals("ORD-001", saved.getOrderId());
        assertEquals(new BigDecimal("30.00"), saved.getDiscountAmount());
        assertEquals(new BigDecimal("170.00"), saved.getPayAmount());
        assertEquals(0, saved.getStatus());

        assertEquals(90001L, resp.getId());
        assertEquals(0, resp.getStatus());
        assertEquals(1, resp.getUserCouponStatus());
    }

    @Test
    void shouldRejectLockWhenAlreadyLockedNotEligibleOrDuplicateOrder() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        LocalDateTime now = LocalDateTime.now();

        UserCouponDO lockedUc = userCoupon(1L, 1001L, 102L, now.minusDays(1), now.plusDays(10));
        lockedUc.setStatus(1);
        when(userCouponMapper.selectOne(any())).thenReturn(lockedUc);

        CouponLockReq req = new CouponLockReq();
        req.setOrderId("ORD-001");
        req.setUserCouponId(1L);
        req.setItems(List.of(CartItemReq.builder().goodsCode("SKU-1").unitPrice(new BigDecimal("250.00")).quantity(1).build()));
        ServiceException exLocked = assertThrows(ServiceException.class, () -> service.lockCoupon(req));
        assertEquals(BaseErrorCode.COUPON_ALREADY_LOCKED.code(), exLocked.getErrorCode());

        UserCouponDO unusedUc = userCoupon(1L, 1001L, 102L, now.minusDays(1), now.plusDays(10));
        CouponTemplateDO tpl = template(102L, 1001L, "满200减30", 1, 1, null,
                "{\"termsOfUse\":200,\"maximumDiscountAmount\":30}");
        when(userCouponMapper.selectOne(any())).thenReturn(unusedUc);
        when(couponTemplateMapper.selectOne(any())).thenReturn(tpl);

        CouponLockReq lowAmountReq = new CouponLockReq();
        lowAmountReq.setOrderId("ORD-002");
        lowAmountReq.setUserCouponId(1L);
        lowAmountReq.setItems(List.of(CartItemReq.builder().goodsCode("SKU-1").unitPrice(new BigDecimal("100.00")).quantity(1).build()));
        ServiceException exUnmet = assertThrows(ServiceException.class, () -> service.lockCoupon(lowAmountReq));
        assertEquals(BaseErrorCode.COUPON_STATE_INVALID.code(), exUnmet.getErrorCode());

        when(userCouponMapper.lockCoupon(2001L, 1L)).thenReturn(1);
        when(couponSettlementMapper.insert(any(CouponSettlementDO.class))).thenThrow(new DuplicateKeyException("uk_order_id"));
        ServiceException exDup = assertThrows(ServiceException.class, () -> service.lockCoupon(req));
        assertEquals(BaseErrorCode.SETTLEMENT_ORDER_DUPLICATE.code(), exDup.getErrorCode());
    }

    @Test
    void shouldVerifyLockedSettlementSuccessfully() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        CouponSettlementDO settlement = CouponSettlementDO.builder()
                .id(90001L).orderId("ORD-001").userId(2001L).userCouponId(1L).couponTemplateId(102L)
                .originalAmount(new BigDecimal("200.00")).discountAmount(new BigDecimal("30.00"))
                .payAmount(new BigDecimal("170.00")).status(0).build();
        when(couponSettlementMapper.selectOne(any())).thenReturn(settlement);
        when(couponSettlementMapper.verifySettlement(90001L, 2001L)).thenReturn(1);
        when(userCouponMapper.verifyCoupon(any(), any(), any())).thenReturn(1);

        CouponSettlementOrderReq req = new CouponSettlementOrderReq();
        req.setOrderId("ORD-001");
        CouponSettlementResp resp = service.verifyCoupon(req);

        assertEquals(1, resp.getStatus());
        assertEquals(2, resp.getUserCouponStatus());
        assertNotNull(resp.getUseTime());
    }

    @Test
    void shouldRejectVerifyWhenNotFoundOrAlreadyVerified() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        CouponSettlementOrderReq req = new CouponSettlementOrderReq();
        req.setOrderId("ORD-MISSING");

        when(couponSettlementMapper.selectOne(any())).thenReturn(null);
        ServiceException exMissing = assertThrows(ServiceException.class, () -> service.verifyCoupon(req));
        assertEquals(BaseErrorCode.SETTLEMENT_NOT_FOUND.code(), exMissing.getErrorCode());

        CouponSettlementDO verified = CouponSettlementDO.builder().id(90001L).orderId("ORD-001").userId(2001L).status(1).build();
        when(couponSettlementMapper.selectOne(any())).thenReturn(verified);
        ServiceException exState = assertThrows(ServiceException.class, () -> service.verifyCoupon(req));
        assertEquals(BaseErrorCode.COUPON_STATE_INVALID.code(), exState.getErrorCode());
    }

    @Test
    void shouldRefundUnexpiredCouponBackToUnused() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        LocalDateTime now = LocalDateTime.now();
        CouponSettlementDO settlement = CouponSettlementDO.builder()
                .id(90001L).orderId("ORD-001").userId(2001L).userCouponId(1L).couponTemplateId(102L)
                .originalAmount(new BigDecimal("200.00")).discountAmount(new BigDecimal("30.00"))
                .payAmount(new BigDecimal("170.00")).status(1).build();
        UserCouponDO uc = userCoupon(1L, 1001L, 102L, now.minusDays(1), now.plusDays(5));

        when(couponSettlementMapper.selectOne(any())).thenReturn(settlement);
        when(userCouponMapper.selectOne(any())).thenReturn(uc);
        when(couponSettlementMapper.refundSettlement(90001L, 2001L)).thenReturn(1);
        when(userCouponMapper.rollbackCoupon(2001L, 1L, 0)).thenReturn(1);

        CouponSettlementOrderReq req = new CouponSettlementOrderReq();
        req.setOrderId("ORD-001");
        CouponSettlementResp resp = service.refundCoupon(req);

        assertEquals(2, resp.getStatus());
        assertEquals(0, resp.getUserCouponStatus());
        assertNull(resp.getUseTime());
        verify(userCouponMapper).rollbackCoupon(2001L, 1L, 0);
    }

    @Test
    void shouldRefundExpiredCouponToExpired() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        LocalDateTime now = LocalDateTime.now();
        CouponSettlementDO settlement = CouponSettlementDO.builder()
                .id(90001L).orderId("ORD-002").userId(2001L).userCouponId(2L).couponTemplateId(102L)
                .originalAmount(new BigDecimal("200.00")).discountAmount(new BigDecimal("30.00"))
                .payAmount(new BigDecimal("170.00")).status(0).build();
        UserCouponDO expiredUc = userCoupon(2L, 1001L, 102L, now.minusDays(10), now.minusMinutes(1));

        when(couponSettlementMapper.selectOne(any())).thenReturn(settlement);
        when(userCouponMapper.selectOne(any())).thenReturn(expiredUc);
        when(couponSettlementMapper.refundSettlement(90001L, 2001L)).thenReturn(1);
        when(userCouponMapper.rollbackCoupon(2001L, 2L, 3)).thenReturn(1);

        CouponSettlementOrderReq req = new CouponSettlementOrderReq();
        req.setOrderId("ORD-002");
        CouponSettlementResp resp = service.refundCoupon(req);

        assertEquals(2, resp.getStatus());
        assertEquals(3, resp.getUserCouponStatus());
        verify(userCouponMapper).rollbackCoupon(2001L, 2L, 3);
    }

    @Test
    void shouldRejectDuplicateRefund() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        CouponSettlementDO alreadyRefunded = CouponSettlementDO.builder()
                .id(90001L).orderId("ORD-002").userId(2001L).status(2).build();
        when(couponSettlementMapper.selectOne(any())).thenReturn(alreadyRefunded);

        CouponSettlementOrderReq req = new CouponSettlementOrderReq();
        req.setOrderId("ORD-002");

        ServiceException exDup = assertThrows(ServiceException.class, () -> service.refundCoupon(req));
        assertEquals(BaseErrorCode.COUPON_STATE_INVALID.code(), exDup.getErrorCode());
        verify(couponSettlementMapper, never()).refundSettlement(any(), any());
    }

    @Test
    void shouldRejectLockWhenSpecificGoodsMismatchOrCasReturnsZero() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        LocalDateTime now = LocalDateTime.now();

        UserCouponDO ucSpecific = userCoupon(10L, 1001L, 104L, now.minusDays(1), now.plusDays(10));
        CouponTemplateDO tplSpecific = template(104L, 1001L, "VIP立减10", 0, 0, "SKU-VIP",
                "{\"maximumDiscountAmount\":10}");
        when(userCouponMapper.selectOne(any())).thenReturn(ucSpecific);
        when(couponTemplateMapper.selectOne(any())).thenReturn(tplSpecific);

        CouponLockReq specificReq = new CouponLockReq();
        specificReq.setOrderId("ORD-SPEC-001");
        specificReq.setUserCouponId(10L);
        specificReq.setShopId(1001L);
        specificReq.setItems(List.of(CartItemReq.builder().goodsCode("SKU-001").unitPrice(new BigDecimal("100.00")).quantity(1).build()));

        ServiceException exGoods = assertThrows(ServiceException.class, () -> service.lockCoupon(specificReq));
        assertEquals(BaseErrorCode.COUPON_STATE_INVALID.code(), exGoods.getErrorCode());
        verify(userCouponMapper, never()).lockCoupon(any(), any());

        UserCouponDO ucFull = userCoupon(11L, 1001L, 101L, now.minusDays(1), now.plusDays(10));
        CouponTemplateDO tplFull = template(101L, 1001L, "立减15", 0, 1, null, "{\"maximumDiscountAmount\":15}");
        when(userCouponMapper.selectOne(any())).thenReturn(ucFull);
        when(couponTemplateMapper.selectOne(any())).thenReturn(tplFull);
        when(userCouponMapper.lockCoupon(2001L, 11L)).thenReturn(0);

        CouponLockReq casFailReq = new CouponLockReq();
        casFailReq.setOrderId("ORD-CAS-001");
        casFailReq.setUserCouponId(11L);
        casFailReq.setShopId(1001L);
        casFailReq.setItems(List.of(CartItemReq.builder().goodsCode("SKU-001").unitPrice(new BigDecimal("100.00")).quantity(1).build()));

        ServiceException exCas = assertThrows(ServiceException.class, () -> service.lockCoupon(casFailReq));
        assertEquals(BaseErrorCode.COUPON_ALREADY_LOCKED.code(), exCas.getErrorCode());
        verify(couponSettlementMapper, never()).insert(any(CouponSettlementDO.class));
    }

    @Test
    void shouldRejectVerifyWhenUserCouponCasReturnsZero() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        CouponSettlementDO settlement = CouponSettlementDO.builder()
                .id(90001L).orderId("ORD-001").userId(2001L).userCouponId(1L).status(0).build();
        when(couponSettlementMapper.selectOne(any())).thenReturn(settlement);
        when(couponSettlementMapper.verifySettlement(90001L, 2001L)).thenReturn(1);
        when(userCouponMapper.verifyCoupon(any(), any(), any())).thenReturn(0);

        CouponSettlementOrderReq req = new CouponSettlementOrderReq();
        req.setOrderId("ORD-001");

        ServiceException ex = assertThrows(ServiceException.class, () -> service.verifyCoupon(req));
        assertEquals(BaseErrorCode.COUPON_STATE_INVALID.code(), ex.getErrorCode());
    }

    @Test
    void shouldRejectRefundWhenSettlementNotFoundOrRollbackCasReturnsZero() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        CouponSettlementOrderReq req = new CouponSettlementOrderReq();
        req.setOrderId("ORD-REFUND-ERR");

        when(couponSettlementMapper.selectOne(any())).thenReturn(null);
        ServiceException exNotFound = assertThrows(ServiceException.class, () -> service.refundCoupon(req));
        assertEquals(BaseErrorCode.SETTLEMENT_NOT_FOUND.code(), exNotFound.getErrorCode());

        LocalDateTime now = LocalDateTime.now();
        CouponSettlementDO settlement = CouponSettlementDO.builder()
                .id(90002L).orderId("ORD-REFUND-ERR").userId(2001L).userCouponId(1L).status(1).build();
        UserCouponDO uc = userCoupon(1L, 1001L, 102L, now.minusDays(1), now.plusDays(5));
        when(couponSettlementMapper.selectOne(any())).thenReturn(settlement);
        when(userCouponMapper.selectOne(any())).thenReturn(uc);
        when(couponSettlementMapper.refundSettlement(90002L, 2001L)).thenReturn(1);
        when(userCouponMapper.rollbackCoupon(2001L, 1L, 0)).thenReturn(0);

        ServiceException exCas = assertThrows(ServiceException.class, () -> service.refundCoupon(req));
        assertEquals(BaseErrorCode.COUPON_STATE_INVALID.code(), exCas.getErrorCode());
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
