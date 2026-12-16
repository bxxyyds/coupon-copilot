package com.couponcopilot.core.cache;

import com.couponcopilot.core.dto.resp.CouponTemplateResp;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.redisson.api.BatchOptions;
import org.redisson.api.RBatch;
import org.redisson.api.RBucket;
import org.redisson.api.RMap;
import org.redisson.api.RMapAsync;
import org.redisson.api.RedissonClient;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CouponTemplateCacheTest {
    private static final String KEY = "cc:tpl:info:123";
    private final RedissonClient redis = mock(RedissonClient.class);
    private final CouponTemplateCache cache = new CouponTemplateCache(redis, new ObjectMapper().findAndRegisterModules());

    @Test
    void shouldWriteStringFieldsWithAbsoluteExpiry() {
        RBatch batch = mock(RBatch.class);
        RMapAsync<String, String> hash = mock(RMapAsync.class);
        when(redis.createBatch(any(BatchOptions.class))).thenReturn(batch);
        when(batch.<String, String>getMap(KEY)).thenReturn(hash);
        LocalDateTime end = LocalDateTime.of(2099, 1, 1, 0, 0);
        cache.put(CouponTemplateResp.builder().id(123L).shopId(0L).stock(100).status(0).validEndTime(end).build());
        verify(hash).fastPutIfAbsentAsync("stock", "100");
        verify(hash).fastPutIfAbsentAsync("status", "0");
        verify(hash).putAllAsync(argThat(fields -> !fields.containsKey("stock") && !fields.containsKey("status")
                && "0".equals(fields.get("shopId")) && !fields.containsKey("goodsCode")));
        verify(hash).expireAsync(end.atZone(ZoneId.of("Asia/Shanghai")).toInstant());
        verify(batch).execute();
    }

    @Test
    void shouldScopeNullMarkerToShopAndExpireAfterFiveMinutes() {
        RBucket<String> marker = mock(RBucket.class);
        when(redis.<String>getBucket("cc:tpl:null:123")).thenReturn(marker);
        cache.markMissing(1L, 123L);
        verify(marker).set("1", Duration.ofMinutes(5));
        when(marker.get()).thenReturn("1");
        assertTrue(cache.isMissing(1L, 123L));
        assertFalse(cache.isMissing(2L, 123L));
        cache.clearMissing(123L);
        verify(marker).delete();
    }

    @Test
    void shouldSkipExpiredTemplate() {
        cache.put(CouponTemplateResp.builder().id(123L).validEndTime(LocalDateTime.of(2020, 1, 1, 0, 0)).build());
        verifyNoInteractions(redis);
    }

    @Test
    void shouldIsolateShopAndAcceptPlatformId() {
        RMap<String, String> hash = mock(RMap.class);
        when(redis.<String, String>getMap(KEY)).thenReturn(hash);
        when(hash.readAllMap()).thenReturn(Map.of("shopId", "0", "id", "123", "stock", "10",
                "status", "0", "validEndTime", "2099-01-01 00:00:00"));
        assertNull(cache.get(1L, 123L));
        assertEquals(10, cache.get(0L, 123L).getStock());
        verify(hash, never()).delete();
    }

    @Test
    void shouldTreatRedisFailureAsMissAndPreserveSuccessfulWrites() {
        when(redis.getMap(KEY)).thenThrow(new IllegalStateException("offline"));
        when(redis.createBatch(any(BatchOptions.class))).thenThrow(new IllegalStateException("offline"));
        assertNull(cache.get(1L, 123L));
        assertDoesNotThrow(() -> cache.invalidate(123L));
        assertDoesNotThrow(() -> cache.put(CouponTemplateResp.builder().id(123L)
                .validEndTime(LocalDateTime.of(2099, 1, 1, 0, 0)).build()));
    }
}
