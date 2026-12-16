package com.couponcopilot.core.cache;

import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.common.idempotent.IdempotentResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.redisson.api.RBucket;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RedisIdempotentStoreTest {
    private final RedissonClient redis = mock(RedissonClient.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final RedisIdempotentStore store = new RedisIdempotentStore(redis, mapper);

    @Test
    void storesJsonForOneDay() throws Exception {
        RBucket<String> bucket = mock(RBucket.class);
        when(redis.<String>getBucket("cc:idem:result:op")).thenReturn(bucket);
        var result = new IdempotentResult("hash", mapper.createObjectNode().put("id", "123"));
        String json = mapper.writeValueAsString(result);
        store.save("op", result);
        verify(bucket).set(json, Duration.ofHours(24));
        when(bucket.get()).thenReturn(json);
        assertEquals(result, store.find("op"));
    }

    @Test
    void doesNotTreatOutageAsCacheMiss() {
        when(redis.getBucket(anyString())).thenThrow(new RedisException("offline"));
        assertThrows(ServiceException.class, () -> store.find("op"));
    }

    @Test
    void onlyOwnerReceivesUnlockHandle() throws InterruptedException {
        RLock lock = mock(RLock.class);
        when(redis.getLock("cc:idem:submit:op")).thenReturn(lock);
        when(lock.tryLock(2, TimeUnit.SECONDS)).thenReturn(true);
        assertNull(store.tryAcquire("op", false));
        verify(lock, never()).unlock();
        store.tryAcquire("op", true).close();
        verify(lock).unlock();
    }

    @Test
    void restoresInterruptFlag() throws InterruptedException {
        RLock lock = mock(RLock.class);
        when(redis.getLock(anyString())).thenReturn(lock);
        when(lock.tryLock(2, TimeUnit.SECONDS)).thenThrow(new InterruptedException());
        try {
            assertThrows(ServiceException.class, () -> store.tryAcquire("op", true));
            assertTrue(Thread.currentThread().isInterrupted());
            verify(lock, never()).unlock();
        } finally {
            Thread.interrupted();
        }
    }
}
