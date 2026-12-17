package com.couponcopilot.core.mq;

import com.couponcopilot.core.cache.CouponRedeemCache;
import com.couponcopilot.core.mq.consumer.CouponRedeemMessageHandler;
import com.couponcopilot.core.mq.model.CouponRedeemEvent;
import com.couponcopilot.core.service.CouponDelayService;
import com.couponcopilot.core.service.CouponRedeemPersistenceService;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionSystemException;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class CouponRedeemMessageHandlerTest {
    private final CouponRedeemPersistenceService persistence = mock(CouponRedeemPersistenceService.class);
    private final CouponRedeemCache cache = mock(CouponRedeemCache.class);
    private final CouponDelayService delays = mock(CouponDelayService.class);
    private final CouponRedeemMessageHandler handler = new CouponRedeemMessageHandler(persistence, cache, delays);
    private final CouponRedeemEvent event = CouponRedeemProducerTest.event();

    @Test
    void completesReservationAfterSave() {
        handler.consume("redeem:99", event);
        var order = inOrder(persistence, cache, delays);
        order.verify(persistence).save(event);
        order.verify(cache).complete(123L, 7L, 99L);
        order.verify(delays).dispatch(any());
    }

    @Test
    void propagatesSaveFailureAndKeepsReservation() {
        doThrow(new IllegalStateException()).when(persistence).save(event);
        assertThrows(IllegalStateException.class, () -> handler.consume("redeem:99", event));
        verifyNoInteractions(cache);
    }

    @Test
    void unknownCommitCannotClearPendingOrRefundReservation() {
        doThrow(new TransactionSystemException("unknown")).when(persistence).save(event);
        assertThrows(TransactionSystemException.class, () -> handler.consume("redeem:99", event));
        verifyNoInteractions(cache);
    }

    @Test
    void propagatesCacheFailureForRetry() {
        doThrow(new IllegalStateException()).when(cache).complete(123L, 7L, 99L);
        assertThrows(IllegalStateException.class, () -> handler.consume("redeem:99", event));
        verify(persistence).save(event);
    }
}
