package com.couponcopilot.core.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.errorcode.BaseErrorCode;
import com.couponcopilot.common.exception.ClientException;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.cache.CouponTemplateBloomFilter;
import com.couponcopilot.core.cache.CouponRedeemCache;
import com.couponcopilot.core.cache.CouponTemplateCache;
import com.couponcopilot.core.cache.CouponTemplateQueryLock;
import com.couponcopilot.core.dao.entity.CouponTemplateDO;
import com.couponcopilot.core.dao.entity.UserCouponDO;
import com.couponcopilot.core.dao.mapper.CouponTemplateMapper;
import com.couponcopilot.core.dao.mapper.UserCouponMapper;
import com.couponcopilot.core.dto.req.CouponRedeemReq;
import com.couponcopilot.core.dto.req.CouponSearchReq;
import com.couponcopilot.core.dto.req.UserCouponPageReq;
import com.couponcopilot.core.dto.resp.CouponTemplateResp;
import com.couponcopilot.core.dto.resp.PageResp;
import com.couponcopilot.core.dto.resp.UserCouponResp;
import com.couponcopilot.core.service.impl.CouponCustomerServiceImpl;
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
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CouponCustomerServiceImplTest {

    @Mock
    private CouponTemplateQueryLock queryLock;

    @Mock
    private CouponRedeemCache redeemCache;

    @Mock
    private CouponTemplateBloomFilter bloom;

    @Mock
    private CouponTemplateCache cache;

    @Mock
    private CouponTemplateMapper couponTemplateMapper;

    @Mock
    private UserCouponMapper userCouponMapper;

    private CouponCustomerServiceImpl service;

    @BeforeEach
    void setUp() {
        TransactionTemplate directTxTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) throws TransactionException {
                TransactionSynchronizationManager.initSynchronization();
                try {
                    return action.doInTransaction(new SimpleTransactionStatus());
                } catch (RuntimeException ex) {
                    TransactionSynchronizationManager.getSynchronizations().forEach(
                            sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
                    throw ex;
                } finally {
                    TransactionSynchronizationManager.clearSynchronization();
                }
            }
        };
        org.mockito.Mockito.lenient().when(queryLock.withStockLock(any(), org.mockito.ArgumentMatchers.anyBoolean(), any()))
                .thenAnswer(call -> call.<java.util.function.Supplier<?>>getArgument(2).get());
        org.mockito.Mockito.lenient().when(queryLock.withUserLock(any(), any(), any()))
                .thenAnswer(call -> call.<java.util.function.Supplier<?>>getArgument(2).get());
        service = new CouponCustomerServiceImpl(
                couponTemplateMapper,
                userCouponMapper,
                directTxTemplate,
                new ObjectMapper(), cache, bloom, queryLock, redeemCache
        );
    }

    private void simulateLockResult(boolean acquired) {
        when(queryLock.execute(any(), any(), any())).thenAnswer(invocation -> {
            java.util.function.Supplier<CouponTemplateResp> action = invocation.getArgument(acquired ? 1 : 2);
            return action.get();
        });
    }

    @Test
    void shouldUseDetailFilledWhileWaiting() {
        simulateLockResult(true);
        CouponTemplateResp cached = CouponTemplateResp.from(activeTemplate(1001L, 100L, 50));
        when(cache.get(1001L, 100L)).thenReturn(null, cached);
        assertEquals(cached, service.getTemplateDetail(1001L, 100L));
        verify(couponTemplateMapper, never()).selectOne(any());
    }

    @Test
    void shouldUseNullMarkerFilledWhileWaiting() {
        simulateLockResult(true);
        when(cache.isMissing(1001L, 100L)).thenReturn(false, true);
        ServiceException ex = assertThrows(ServiceException.class, () -> service.getTemplateDetail(1001L, 100L));
        assertEquals(BaseErrorCode.COUPON_TEMPLATE_NOT_FOUND.code(), ex.getErrorCode());
        verify(couponTemplateMapper, never()).selectOne(any());
    }

    @Test
    void shouldRecheckCacheWithoutSqlOnTimeout() {
        simulateLockResult(false);
        CouponTemplateResp cached = CouponTemplateResp.from(activeTemplate(1001L, 100L, 50));
        when(cache.get(1001L, 100L)).thenReturn(null, cached);
        assertEquals(cached, service.getTemplateDetail(1001L, 100L));
        ServiceException ex = assertThrows(ServiceException.class, () -> service.getTemplateDetail(1001L, 101L));
        assertEquals(BaseErrorCode.SERVICE_ERROR.code(), ex.getErrorCode());
        verify(couponTemplateMapper, never()).selectOne(any());
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void shouldSkipDatabaseOnCacheHit() {
        CouponTemplateResp cached = CouponTemplateResp.from(activeTemplate(1001L, 100L, 50));
        when(cache.get(1001L, 100L)).thenReturn(cached);
        assertEquals(cached, service.getTemplateDetail(1001L, 100L));
        verify(queryLock, never()).execute(any(), any(), any());
        verify(couponTemplateMapper, never()).selectOne(any());
    }

    @Test
    void shouldGetTemplateDetailByShopAndId() {
        simulateLockResult(true);
        CouponTemplateDO tpl = activeTemplate(1001L, 100L, 50);
        when(couponTemplateMapper.selectOne(any())).thenReturn(tpl);

        CouponTemplateResp resp = service.getTemplateDetail(1001L, 100L);
        assertEquals(100L, resp.getId());
        assertEquals(1001L, resp.getShopId());
        assertEquals(50, resp.getStock());
        verify(cache).put(resp);
    }

    @Test
    void shouldSkipSqlForBloomNegative() {
        when(bloom.definitelyAbsent(1001L, 999L)).thenReturn(true);
        ServiceException ex = assertThrows(ServiceException.class, () -> service.getTemplateDetail(1001L, 999L));
        assertEquals(BaseErrorCode.COUPON_TEMPLATE_NOT_FOUND.code(), ex.getErrorCode());
        verify(couponTemplateMapper, never()).selectOne(any());
        verify(cache, never()).markMissing(any(), any());
    }

    @Test
    void shouldSkipSqlForCachedMiss() {
        when(cache.isMissing(1001L, 999L)).thenReturn(true);
        assertThrows(ServiceException.class, () -> service.getTemplateDetail(1001L, 999L));
        verify(couponTemplateMapper, never()).selectOne(any());
        verify(bloom, never()).definitelyAbsent(any(), any());
    }

    @Test
    void shouldThrowWhenTemplateDetailNotFound() {
        simulateLockResult(true);
        when(couponTemplateMapper.selectOne(any())).thenReturn(null);

        ServiceException ex = assertThrows(ServiceException.class, () -> service.getTemplateDetail(1001L, 999L));
        verify(cache).markMissing(1001L, 999L);
        assertEquals(BaseErrorCode.COUPON_TEMPLATE_NOT_FOUND.code(), ex.getErrorCode());
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldSearchActiveCouponsWithPagination() {
        CouponTemplateDO tpl = activeTemplate(1001L, 100L, 50);
        when(couponTemplateMapper.selectPage(any(Page.class), any())).thenAnswer(invocation -> {
            Page<CouponTemplateDO> page = invocation.getArgument(0);
            page.setTotal(1L);
            page.setRecords(List.of(tpl));
            return page;
        });

        CouponSearchReq req = new CouponSearchReq();
        req.setKeyword("满200");
        PageResp<CouponTemplateResp> resp = service.searchCoupons(req);

        assertEquals(1L, resp.getTotal());
        assertEquals(1, resp.getRecords().size());
        assertEquals("满200减30店铺券", resp.getRecords().get(0).getName());
    }

    @Test
    void shouldRedeemCouponSuccessfullyAndIncrementReceiveCount() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        CouponTemplateDO tpl = activeTemplate(1001L, 100L, 10);
        when(cache.get(any(), any())).thenReturn(CouponTemplateResp.from(tpl));
        when(redeemCache.reserve(any(), any(), org.mockito.Mockito.anyInt())).thenReturn(2);
        when(couponTemplateMapper.decrementStock(1001L, 100L)).thenReturn(1);
        when(userCouponMapper.insert(any(UserCouponDO.class))).thenAnswer(invocation -> {
            UserCouponDO arg = invocation.getArgument(0);
            arg.setId(5001L);
            return 1;
        });

        CouponRedeemReq req = new CouponRedeemReq();
        req.setShopId(1001L);
        req.setTemplateId(100L);
        UserCouponResp resp = service.redeemCoupon(req);

        ArgumentCaptor<UserCouponDO> captor = ArgumentCaptor.forClass(UserCouponDO.class);
        verify(userCouponMapper).insert(captor.capture());
        verify(redeemCache).reserve(any(), org.mockito.Mockito.eq(2001L), org.mockito.Mockito.eq(2));
        UserCouponDO saved = captor.getValue();
        assertEquals(2001L, saved.getUserId());
        assertEquals(1001L, saved.getShopId());
        assertEquals(100L, saved.getCouponTemplateId());
        assertEquals(2, saved.getReceiveCount());
        assertEquals(0, saved.getSource());
        assertEquals(0, saved.getStatus());

        assertEquals(5001L, resp.getId());
        assertEquals("满200减30店铺券", resp.getTemplateName());
        assertEquals(2, resp.getReceiveCount());
        assertNotNull(resp.getReceiveTime());
    }

    @Test
    void shouldNotCompensateWhenCommitResultIsUnknown() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        TransactionTemplate uncertain = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                TransactionSynchronizationManager.initSynchronization();
                try {
                    action.doInTransaction(new SimpleTransactionStatus());
                    TransactionSynchronizationManager.getSynchronizations().forEach(
                            sync -> sync.afterCompletion(TransactionSynchronization.STATUS_UNKNOWN));
                    throw new org.springframework.transaction.TransactionSystemException("commit outcome unknown");
                } finally {
                    TransactionSynchronizationManager.clearSynchronization();
                }
            }
        };
        service = new CouponCustomerServiceImpl(couponTemplateMapper, userCouponMapper, uncertain,
                new ObjectMapper(), cache, bloom, queryLock, redeemCache);
        when(cache.get(1001L, 100L)).thenReturn(CouponTemplateResp.from(activeTemplate(1001L, 100L, 10)));
        when(redeemCache.reserve(any(), any(), org.mockito.Mockito.anyInt())).thenReturn(1);
        when(couponTemplateMapper.decrementStock(1001L, 100L)).thenReturn(1);
        when(userCouponMapper.insert(any(UserCouponDO.class))).thenReturn(1);
        CouponRedeemReq req = new CouponRedeemReq();
        req.setShopId(1001L);
        req.setTemplateId(100L);
        assertThrows(org.springframework.transaction.TransactionSystemException.class, () -> service.redeemCoupon(req));
        verify(redeemCache, never()).rollback(any(), any(), org.mockito.Mockito.anyInt(), org.mockito.Mockito.anyBoolean());
    }

    @Test
    void shouldRejectRedeemForNonCustomerRole() {
        UserContext.set(UserInfo.builder().role(UserRole.MERCHANT).userId(9001L).shopId(1001L).build());
        CouponRedeemReq req = new CouponRedeemReq();
        req.setShopId(1001L);
        req.setTemplateId(100L);

        assertThrows(ClientException.class, () -> service.redeemCoupon(req));
        verify(couponTemplateMapper, never()).decrementStock(any(), any());
    }

    @Test
    void shouldRejectRedeemWhenNotStartedEndedOrExpired() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        CouponRedeemReq req = new CouponRedeemReq();
        req.setShopId(1001L);
        req.setTemplateId(100L);

        CouponTemplateDO notStarted = activeTemplate(1001L, 100L, 10);
        notStarted.setValidStartTime(LocalDateTime.now().plusHours(2));
        when(cache.get(any(), any())).thenReturn(CouponTemplateResp.from(notStarted));
        ServiceException ex1 = assertThrows(ServiceException.class, () -> service.redeemCoupon(req));
        assertEquals(BaseErrorCode.COUPON_NOT_STARTED.code(), ex1.getErrorCode());

        CouponTemplateDO ended = activeTemplate(1001L, 100L, 10);
        ended.setStatus(1);
        when(cache.get(any(), any())).thenReturn(CouponTemplateResp.from(ended));
        ServiceException ex2 = assertThrows(ServiceException.class, () -> service.redeemCoupon(req));
        assertEquals(BaseErrorCode.COUPON_TEMPLATE_ENDED.code(), ex2.getErrorCode());

        CouponTemplateDO expired = activeTemplate(1001L, 100L, 10);
        expired.setValidStartTime(LocalDateTime.now().minusDays(10));
        expired.setValidEndTime(LocalDateTime.now().minusMinutes(1));
        when(cache.get(any(), any())).thenReturn(CouponTemplateResp.from(expired));
        ServiceException ex3 = assertThrows(ServiceException.class, () -> service.redeemCoupon(req));
        assertEquals(BaseErrorCode.COUPON_TEMPLATE_ENDED.code(), ex3.getErrorCode());
    }

    @Test
    void shouldRejectRedeemWhenReceiveLimitExceeded() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        CouponTemplateDO tpl = activeTemplate(1001L, 100L, 10);
        when(cache.get(any(), any())).thenReturn(CouponTemplateResp.from(tpl));
        when(redeemCache.reserve(any(), any(), org.mockito.Mockito.anyInt()))
                .thenThrow(new ServiceException(BaseErrorCode.COUPON_RECEIVE_LIMIT_EXCEEDED));

        CouponRedeemReq req = new CouponRedeemReq();
        req.setShopId(1001L);
        req.setTemplateId(100L);

        ServiceException ex = assertThrows(ServiceException.class, () -> service.redeemCoupon(req));
        assertEquals(BaseErrorCode.COUPON_RECEIVE_LIMIT_EXCEEDED.code(), ex.getErrorCode());
        verify(couponTemplateMapper, never()).decrementStock(any(), any());
    }

    @Test
    void shouldRejectRedeemWhenStockNotEnough() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        CouponTemplateDO tpl = activeTemplate(1001L, 100L, 0);
        when(cache.get(any(), any())).thenReturn(CouponTemplateResp.from(tpl));
        when(redeemCache.reserve(any(), any(), org.mockito.Mockito.anyInt())).thenReturn(1);
        when(couponTemplateMapper.decrementStock(1001L, 100L)).thenReturn(0);

        CouponRedeemReq req = new CouponRedeemReq();
        req.setShopId(1001L);
        req.setTemplateId(100L);

        ServiceException ex = assertThrows(ServiceException.class, () -> service.redeemCoupon(req));
        assertEquals(BaseErrorCode.COUPON_STOCK_NOT_ENOUGH.code(), ex.getErrorCode());
        verify(userCouponMapper, never()).insert(any(UserCouponDO.class));
        verify(redeemCache).rollback(100L, 2001L, 1, false);
    }

    @Test
    void shouldTranslateDuplicateKeyExceptionToReceiveLimitExceeded() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        CouponTemplateDO tpl = activeTemplate(1001L, 100L, 10);
        when(cache.get(any(), any())).thenReturn(CouponTemplateResp.from(tpl));
        when(redeemCache.reserve(any(), any(), org.mockito.Mockito.anyInt())).thenReturn(1);
        when(couponTemplateMapper.decrementStock(1001L, 100L)).thenReturn(1);
        when(userCouponMapper.insert(any(UserCouponDO.class))).thenThrow(new DuplicateKeyException("uk_user_tpl_cnt"));

        CouponRedeemReq req = new CouponRedeemReq();
        req.setShopId(1001L);
        req.setTemplateId(100L);

        ServiceException ex = assertThrows(ServiceException.class, () -> service.redeemCoupon(req));
        assertEquals(BaseErrorCode.COUPON_RECEIVE_LIMIT_EXCEEDED.code(), ex.getErrorCode());
        verify(redeemCache).rollback(100L, 2001L, 1, true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldPageUserCouponsAndEnrichTemplateInfo() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        UserCouponDO uc = UserCouponDO.builder()
                .id(5001L)
                .userId(2001L)
                .shopId(1001L)
                .couponTemplateId(100L)
                .receiveCount(1)
                .receiveTime(LocalDateTime.now())
                .validStartTime(LocalDateTime.now().minusDays(1))
                .validEndTime(LocalDateTime.now().plusDays(10))
                .source(0)
                .status(0)
                .build();

        when(userCouponMapper.selectPage(any(Page.class), any())).thenAnswer(invocation -> {
            Page<UserCouponDO> page = invocation.getArgument(0);
            page.setTotal(1L);
            page.setRecords(List.of(uc));
            return page;
        });
        when(couponTemplateMapper.selectList(any())).thenReturn(List.of(activeTemplate(1001L, 100L, 9)));

        UserCouponPageReq req = new UserCouponPageReq();
        req.setStatus(0);
        PageResp<UserCouponResp> resp = service.pageUserCoupons(req);

        assertEquals(1L, resp.getTotal());
        assertEquals(1, resp.getRecords().size());
        assertEquals("满200减30店铺券", resp.getRecords().get(0).getTemplateName());
        assertEquals("{\"termsOfUse\":200,\"maximumDiscountAmount\":30}", resp.getRecords().get(0).getConsumeRule());
    }

    @Test
    void shouldRedeemPlatformCouponWithZeroShopId() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        CouponTemplateDO platformTpl = activeTemplate(0L, 200L, 5);
        platformTpl.setSource(1);
        when(cache.get(any(), any())).thenReturn(CouponTemplateResp.from(platformTpl));
        when(redeemCache.reserve(any(), any(), org.mockito.Mockito.anyInt())).thenReturn(1);
        when(couponTemplateMapper.decrementStock(0L, 200L)).thenReturn(1);
        when(userCouponMapper.insert(any(UserCouponDO.class))).thenAnswer(invocation -> {
            UserCouponDO arg = invocation.getArgument(0);
            arg.setId(6001L);
            return 1;
        });

        CouponRedeemReq req = new CouponRedeemReq();
        req.setShopId(0L);
        req.setTemplateId(200L);
        UserCouponResp resp = service.redeemCoupon(req);

        ArgumentCaptor<UserCouponDO> captor = ArgumentCaptor.forClass(UserCouponDO.class);
        verify(userCouponMapper).insert(captor.capture());
        assertEquals(0L, captor.getValue().getShopId());
        assertEquals(1, captor.getValue().getReceiveCount());
        assertEquals(6001L, resp.getId());
        verify(couponTemplateMapper).decrementStock(0L, 200L);
    }

    @Test
    void shouldRejectRedeemWhenTemplateNotFound() {
        simulateLockResult(true);
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        when(couponTemplateMapper.selectOne(any())).thenReturn(null);

        CouponRedeemReq req = new CouponRedeemReq();
        req.setShopId(1001L);
        req.setTemplateId(999L);

        ServiceException ex = assertThrows(ServiceException.class, () -> service.redeemCoupon(req));
        assertEquals(BaseErrorCode.COUPON_TEMPLATE_NOT_FOUND.code(), ex.getErrorCode());
        verify(couponTemplateMapper, never()).decrementStock(any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldReturnEmptyWalletPageWithoutQueryingTemplates() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        when(userCouponMapper.selectPage(any(Page.class), any())).thenAnswer(invocation -> {
            Page<UserCouponDO> page = invocation.getArgument(0);
            page.setTotal(0L);
            page.setRecords(List.of());
            return page;
        });

        PageResp<UserCouponResp> resp = service.pageUserCoupons(new UserCouponPageReq());
        assertEquals(0L, resp.getTotal());
        assertEquals(0, resp.getRecords().size());
        verify(couponTemplateMapper, never()).selectList(any());
    }

    private static CouponTemplateDO activeTemplate(Long shopId, Long id, int stock) {
        return CouponTemplateDO.builder()
                .id(id)
                .shopId(shopId)
                .name("满200减30店铺券")
                .source(0)
                .target(1)
                .type(1)
                .validStartTime(LocalDateTime.now().minusDays(1))
                .validEndTime(LocalDateTime.now().plusDays(30))
                .stock(stock)
                .receiveRule("{\"limitPerPerson\":2}")
                .consumeRule("{\"termsOfUse\":200,\"maximumDiscountAmount\":30}")
                .status(0)
                .build();
    }
}
