package com.couponcopilot.core.cache;

import com.couponcopilot.common.errorcode.BaseErrorCode;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.common.enums.CouponRedeemResultEnum;
import com.couponcopilot.core.dao.mapper.UserCouponMapper;
import com.couponcopilot.core.dto.resp.CouponTemplateResp;
import org.junit.jupiter.api.Test;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CouponRedeemCacheTest {
    private final RedissonClient redis = mock(RedissonClient.class);
    private final RScript script = mock(RScript.class);
    private final UserCouponMapper users = mock(UserCouponMapper.class);
    private final CouponRedeemCache cache = new CouponRedeemCache(redis, users);
    private final CouponTemplateResp template = CouponTemplateResp.builder().id(123L).shopId(0L)
            .validStartTime(LocalDateTime.of(2026, 1, 1, 0, 0))
            .validEndTime(LocalDateTime.of(2027, 1, 1, 0, 0)).build();

    @Test
    void shouldRecoverMissingCounterAndUseLuaSequence() {
        when(redis.getScript()).thenReturn(script);
        when(users.maxReceiveCount(7L, 123L)).thenReturn(2);
        when(script.<Long>eval(eq(RScript.Mode.READ_WRITE), anyString(), eq(RScript.ReturnType.LONG),
                eq(List.<Object>of("cc:tpl:info:123", "cc:user:limit:7:123", "cc:redeem:pending:123")), any(Object[].class)))
                .thenReturn(-9L, 3L);
        assertEquals(3, cache.reserve(template, 7L, 3, 99L));
        verify(users).maxReceiveCount(7L, 123L);
    }

    @Test
    void shouldRejectIfRedisIsUnavailableWithoutIssuingCoupon() {
        when(redis.getScript()).thenThrow(new RedisException("offline"));
        assertThrows(ServiceException.class, () -> cache.reserve(template, 7L, 1, 99L));
        verifyNoInteractions(users);
    }

    @Test
    void shouldMapLuaFailuresAndRejectUnknownCodes() {
        assertEquals(1, CouponRedeemResultEnum.requireSequence(1));
        assertEquals(BaseErrorCode.COUPON_STOCK_NOT_ENOUGH.code(),
                assertThrows(ServiceException.class, () -> CouponRedeemResultEnum.requireSequence(-3)).getErrorCode());
        assertEquals(BaseErrorCode.COUPON_RECEIVE_LIMIT_EXCEEDED.code(),
                assertThrows(ServiceException.class, () -> CouponRedeemResultEnum.requireSequence(-4)).getErrorCode());
        assertThrows(ServiceException.class, () -> CouponRedeemResultEnum.requireSequence(0));
    }
}
