package com.couponcopilot.core.cache;

import com.couponcopilot.common.exception.ServiceException;
import org.junit.jupiter.api.Test;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;

import java.util.List;

import static com.couponcopilot.common.idempotent.MqConsumeIdempotentStore.State.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RedisMqConsumeIdempotentStoreTest {
    private final RedissonClient redis = mock(RedissonClient.class);
    private final RedisMqConsumeIdempotentStore store = new RedisMqConsumeIdempotentStore(redis);

    @Test
    void mapsScriptResponsesAndRejectsUnknownValues() {
        RScript script = mock(RScript.class);
        when(redis.getScript()).thenReturn(script);
        when(script.<Long>eval(eq(RScript.Mode.READ_WRITE), anyString(), eq(RScript.ReturnType.LONG),
                eq(List.<Object>of("cc:idem:mq:k", "cc:idem:mq-owner:k")), any(Object[].class)))
                .thenReturn(2L, 0L, 1L, -1L, 0L);
        assertEquals(ACQUIRED, store.acquire("k", "a"));
        assertEquals(BUSY, store.acquire("k", "b"));
        assertEquals(DONE, store.acquire("k", "c"));
        assertThrows(ServiceException.class, () -> store.acquire("k", "d"));
        assertThrows(ServiceException.class, () -> store.complete("k", "old"));
    }

    @Test
    void failsClosedOnRedisError() {
        when(redis.getScript()).thenThrow(new RedisException("offline"));
        assertThrows(ServiceException.class, () -> store.acquire("k", "a"));
    }
}
