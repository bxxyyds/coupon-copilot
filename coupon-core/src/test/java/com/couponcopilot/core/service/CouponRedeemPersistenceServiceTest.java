package com.couponcopilot.core.service;

import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.dao.entity.UserCouponDO;
import com.couponcopilot.core.dao.mapper.CouponDelayTaskMapper;
import com.couponcopilot.core.dao.mapper.CouponTemplateMapper;
import com.couponcopilot.core.dao.mapper.UserCouponMapper;
import com.couponcopilot.core.mq.model.CouponRedeemEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CouponRedeemPersistenceServiceTest {
    private final CouponTemplateMapper templates = mock(CouponTemplateMapper.class);
    private final UserCouponMapper coupons = mock(UserCouponMapper.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final TransactionStatus status = mock(TransactionStatus.class);
    private final CouponDelayTaskMapper tasks = mock(CouponDelayTaskMapper.class);
    private final CouponRedeemPersistenceService service = new CouponRedeemPersistenceService(
            templates, coupons, new TransactionTemplate(manager), tasks);
    private final LocalDateTime now = LocalDateTime.now();
    private final CouponRedeemEvent event = new CouponRedeemEvent(99L, 7L, 0L, 123L, 2,
            now, now.minusDays(1), now.plusDays(1));

    CouponRedeemPersistenceServiceTest() {
        when(manager.getTransaction(any())).thenReturn(status);
    }

    @Test
    void commitsWithOriginalIdAndSequence() {
        when(coupons.insert(any(UserCouponDO.class))).thenReturn(1);
        when(templates.decrementStock(0L, 123L)).thenReturn(1);
        service.save(event);
        ArgumentCaptor<UserCouponDO> saved = ArgumentCaptor.forClass(UserCouponDO.class);
        verify(coupons).insert(saved.capture());
        assertEquals(99L, saved.getValue().getId());
        assertEquals(2, saved.getValue().getReceiveCount());
        assertEquals(now, saved.getValue().getReceiveTime());
        verify(manager).commit(status);
    }

    @Test
    void taskInsertFailureRollsBackBothBusinessWrites() {
        when(coupons.insert(any(UserCouponDO.class))).thenReturn(1);
        when(templates.decrementStock(0L, 123L)).thenReturn(1);
        doThrow(new IllegalStateException("task insert failed")).when(tasks).insert(any());
        assertThrows(IllegalStateException.class, () -> service.save(event));
        verify(manager).rollback(status);
        verify(manager, never()).commit(any());
    }

    @Test
    void rollsBackInsertOnStockConflict() {
        when(coupons.insert(any(UserCouponDO.class))).thenReturn(1);
        assertThrows(ServiceException.class, () -> service.save(event));
        verify(manager).rollback(status);
    }

    @Test
    void rejectsAmbientTransactionBeforeWriting() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThrows(ServiceException.class, () -> service.save(event));
            verifyNoInteractions(coupons, templates);
            verify(manager, never()).getTransaction(any());
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void insertFailureRollsBackWithoutDeductingStock() {
        when(coupons.insert(any(UserCouponDO.class))).thenReturn(0);
        assertThrows(ServiceException.class, () -> service.save(event));
        verify(manager).rollback(status);
        verifyNoInteractions(templates);
    }

    @Test
    void propagatesUncertainCommitWithoutRetryingWrites() {
        when(coupons.insert(any(UserCouponDO.class))).thenReturn(1);
        when(templates.decrementStock(0L, 123L)).thenReturn(1);
        doThrow(new TransactionSystemException("unknown")).when(manager).commit(status);
        assertThrows(TransactionSystemException.class, () -> service.save(event));
        verify(coupons).insert(any(UserCouponDO.class));
        verify(templates).decrementStock(0L, 123L);
        verify(manager, never()).rollback(any());
    }

    @Test
    void acknowledgesOnlyTheSamePersistedEvent() {
        when(coupons.insert(any(UserCouponDO.class))).thenThrow(new DuplicateKeyException("duplicate"));
        when(coupons.exists(any())).thenReturn(true, false);
        assertDoesNotThrow(() -> service.save(event));
        assertThrows(DuplicateKeyException.class, () -> service.save(event));
        var order = inOrder(manager, coupons);
        for (int i = 0; i < 2; i++) {
            order.verify(coupons).insert(any(UserCouponDO.class));
            order.verify(manager).rollback(status);
            order.verify(coupons).exists(any());
        }
        verifyNoInteractions(templates);
    }
}
