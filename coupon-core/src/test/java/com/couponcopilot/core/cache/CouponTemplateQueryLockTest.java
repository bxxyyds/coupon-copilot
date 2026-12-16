package com.couponcopilot.core.cache;

import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.dto.resp.CouponTemplateResp;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CouponTemplateQueryLockTest {
    private final RedissonClient redis = mock(RedissonClient.class);
    private final RLock lock = mock(RLock.class);
    private final CouponTemplateQueryLock queryLock = new CouponTemplateQueryLock(redis);
    private final CouponTemplateResp result = new CouponTemplateResp();

    @BeforeEach
    void setUp() {
        when(redis.getLock("cc:lock:tpl:query:123")).thenReturn(lock);
    }

    @Test
    void shouldReleaseOwnedLockOnFailureWithoutRetry() throws InterruptedException {
        when(lock.tryLock(3, TimeUnit.SECONDS)).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);
        IllegalStateException failure = new IllegalStateException("DB unavailable");
        assertSame(failure, assertThrows(IllegalStateException.class, () ->
                queryLock.execute(123L, () -> { throw failure; }, () -> fail())));
        verify(lock).unlock();
    }

    @Test
    void shouldNotUnlockAnotherOwnersLock() throws InterruptedException {
        when(lock.tryLock(3, TimeUnit.SECONDS)).thenReturn(true);
        assertSame(result, queryLock.execute(123L, () -> result, () -> fail()));
        verify(lock, never()).unlock();
    }

    @Test
    void shouldOnlyReadCacheOnTimeout() throws InterruptedException {
        when(lock.tryLock(3, TimeUnit.SECONDS)).thenReturn(false);
        assertSame(result, queryLock.execute(123L, () -> fail(), () -> result));
        verify(lock, never()).unlock();
    }

    @Test
    void shouldAllowFallbackWhenRedisIsDown() throws InterruptedException {
        when(lock.tryLock(3, TimeUnit.SECONDS)).thenThrow(new RedisException("offline"));
        assertSame(result, queryLock.execute(123L, () -> result, () -> fail()));
        verify(lock, never()).unlock();
    }

    @Test
    void shouldPreserveInterruptionAndSkipDatabase() throws InterruptedException {
        when(lock.tryLock(3, TimeUnit.SECONDS)).thenThrow(new InterruptedException());
        try {
            assertThrows(ServiceException.class, () -> queryLock.execute(123L, () -> fail(), () -> fail()));
            assertTrue(Thread.currentThread().isInterrupted());
            verify(lock, never()).unlock();
        } finally {
            Thread.interrupted();
        }
    }
}
