package com.couponcopilot.common.idempotent;

import com.couponcopilot.common.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import static com.couponcopilot.common.idempotent.MqConsumeIdempotentStore.State.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NoMQDuplicateConsumeAspectTest {
    private final MqConsumeIdempotentStore store = mock(MqConsumeIdempotentStore.class);
    private final Runnable business = mock(Runnable.class);
    private Handler proxy;

    static class Handler {
        @NoMQDuplicateConsume
        public void consume(String key, Runnable action) {
            action.run();
        }
    }

    @BeforeEach
    void setUp() {
        AspectJProxyFactory factory = new AspectJProxyFactory(new Handler());
        factory.addAspect(new NoMQDuplicateConsumeAspect(store));
        proxy = factory.getProxy();
    }

    @Test
    void onlyFirstDeliveryRunsBusiness() {
        when(store.acquire(eq("k"), anyString())).thenReturn(ACQUIRED, DONE);
        proxy.consume("k", business);
        proxy.consume("k", business);
        verify(business).run();
        ArgumentCaptor<String> owner = ArgumentCaptor.forClass(String.class);
        verify(store, times(2)).acquire(eq("k"), owner.capture());
        assertNotEquals(owner.getAllValues().get(0), owner.getValue());
        verify(store).complete("k", owner.getAllValues().get(0));
        verify(store, never()).release(any(), any());
    }

    @Test
    void busyAndUnavailableRequireRetryWithoutTakingOver() {
        when(store.acquire(any(), any())).thenReturn(BUSY).thenThrow(new ServiceException("offline"));
        assertThrows(ServiceException.class, () -> proxy.consume("k", business));
        assertThrows(ServiceException.class, () -> proxy.consume("k", business));
        verifyNoInteractions(business);
        verify(store, never()).release(any(), any());
        verify(store, never()).complete(any(), any());
    }

    @Test
    void preservesBusinessErrorEvenWhenReleaseFails() {
        when(store.acquire(any(), any())).thenReturn(ACQUIRED);
        RuntimeException failure = new IllegalStateException("failed");
        doThrow(failure).when(business).run();
        doThrow(new ServiceException("offline")).when(store).release(any(), any());
        assertSame(failure, assertThrows(IllegalStateException.class, () -> proxy.consume("k", business)));
        assertEquals(1, failure.getSuppressed().length);
        verify(store, never()).complete(any(), any());
    }

    @Test
    void retriesWhenCompletionIsUnconfirmed() {
        when(store.acquire(any(), any())).thenReturn(ACQUIRED);
        doThrow(new ServiceException("timeout")).when(store).complete(any(), any());
        assertThrows(ServiceException.class, () -> proxy.consume("k", business));
        ArgumentCaptor<String> owner = ArgumentCaptor.forClass(String.class);
        verify(store).acquire(eq("k"), owner.capture());
        verify(store).release("k", owner.getValue());
    }

    @Test
    void rejectsBlankKeys() {
        assertThrows(ServiceException.class, () -> proxy.consume(" ", business));
        verifyNoInteractions(store, business);
    }
}
