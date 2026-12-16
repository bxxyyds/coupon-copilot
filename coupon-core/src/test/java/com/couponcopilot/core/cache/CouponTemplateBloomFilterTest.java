package com.couponcopilot.core.cache;

import com.couponcopilot.core.dao.mapper.CouponTemplateMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RBloomFilter;
import org.redisson.api.RKeys;
import org.redisson.api.RedissonClient;

import java.util.List;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CouponTemplateBloomFilterTest {
    private final RedissonClient redis = mock(RedissonClient.class);
    private final RBloomFilter<String> filter = mock(RBloomFilter.class);
    private final RKeys keys = mock(RKeys.class);
    private final CouponTemplateMapper mapper = mock(CouponTemplateMapper.class);
    private final CouponTemplateBloomFilter bloom = new CouponTemplateBloomFilter(redis, mapper);

    @BeforeEach
    void setUp() {
        when(redis.<String>getBloomFilter("cc:bf:tpl")).thenReturn(filter);
        when(redis.getKeys()).thenReturn(keys);
        when(keys.countExists("cc:bf:tpl", "{cc:bf:tpl}:config")).thenReturn(2L);
    }

    @Test
    void shouldLoadAllPagesOnlyOncePerShop() {
        List<Long> page = LongStream.rangeClosed(1, 500).boxed().toList();
        when(mapper.selectTemplateIds(0L, 0, 500)).thenReturn(page);
        when(mapper.selectTemplateIds(0L, 500, 500)).thenReturn(List.of(999L));
        when(filter.contains("999")).thenReturn(true);
        assertFalse(bloom.definitelyAbsent(0L, 999L));
        assertTrue(bloom.definitelyAbsent(0L, 888L));
        verify(filter).tryInit(100_000L, 0.01);
        verify(filter).add(List.of("999"));
        verify(mapper).selectTemplateIds(0L, 0, 500);
        verify(mapper).selectTemplateIds(0L, 500, 500);
    }

    @Test
    void shouldRetryIncompleteLoadBeforeRejecting() {
        when(mapper.selectTemplateIds(1L, 0, 500)).thenReturn(LongStream.rangeClosed(1, 500).boxed().toList());
        when(mapper.selectTemplateIds(1L, 500, 500)).thenThrow(new IllegalStateException()).thenReturn(List.of());
        assertFalse(bloom.definitelyAbsent(1L, 999L));
        assertTrue(bloom.definitelyAbsent(1L, 999L));
        verify(mapper, times(2)).selectTemplateIds(1L, 0, 500);
    }

    @Test
    void shouldReloadAfterBitmapLoss() {
        assertTrue(bloom.definitelyAbsent(1L, 2L));
        when(keys.countExists("cc:bf:tpl", "{cc:bf:tpl}:config")).thenReturn(1L, 1L, 2L);
        assertTrue(bloom.definitelyAbsent(1L, 3L));
        verify(mapper, times(2)).selectTemplateIds(1L, 0, 500);
    }

    @Test
    void shouldIgnoreNegativeIfConfigDisappearsDuringLookup() {
        when(keys.countExists("cc:bf:tpl", "{cc:bf:tpl}:config")).thenReturn(2L, 2L, 1L);
        assertTrue(bloom.definitelyAbsent(1L, 2L));
        assertFalse(bloom.definitelyAbsent(1L, 3L));
    }

    @Test
    void shouldReloadAfterRegistrationFailure() {
        when(filter.add("123")).thenThrow(new IllegalStateException());
        bloom.register(1L, 123L);
        when(mapper.selectTemplateIds(1L, 0, 500)).thenReturn(List.of(123L));
        when(filter.contains("123")).thenReturn(true);
        assertFalse(bloom.definitelyAbsent(1L, 123L));
        verify(filter).add(List.of("123"));
    }
}
