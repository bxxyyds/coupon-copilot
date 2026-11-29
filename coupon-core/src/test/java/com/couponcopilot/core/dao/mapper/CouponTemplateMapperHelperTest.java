package com.couponcopilot.core.dao.mapper;

import com.couponcopilot.core.dao.entity.CouponTemplateDO;
import com.couponcopilot.core.dao.entity.UserCouponDO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CouponTemplateMapperHelperTest {

    @Mock
    private CouponTemplateMapper couponTemplateMapper;

    @Test
    void shouldReturnEmptyMapWhenInputNullOrEmpty() {
        Map<Long, CouponTemplateDO> nullResult = CouponTemplateMapper.selectMapByShopGroup(couponTemplateMapper, null);
        Map<Long, CouponTemplateDO> emptyResult = CouponTemplateMapper.selectMapByShopGroup(
                couponTemplateMapper, Collections.emptyList());

        assertTrue(nullResult.isEmpty());
        assertTrue(emptyResult.isEmpty());
        verify(couponTemplateMapper, never()).selectList(any());
    }

    @Test
    void shouldGroupByShopIdIncludingPlatformShopAndDeduplicateIds() {
        List<UserCouponDO> userCoupons = List.of(
                UserCouponDO.builder().id(1L).userId(2001L).shopId(1001L).couponTemplateId(101L).build(),
                UserCouponDO.builder().id(2L).userId(2001L).shopId(1001L).couponTemplateId(101L).build(),
                UserCouponDO.builder().id(3L).userId(2001L).shopId(1001L).couponTemplateId(102L).build(),
                UserCouponDO.builder().id(4L).userId(2001L).shopId(0L).couponTemplateId(201L).build()
        );

        when(couponTemplateMapper.selectList(any())).thenReturn(
                List.of(
                        CouponTemplateDO.builder().id(101L).shopId(1001L).name("店铺券A").build(),
                        CouponTemplateDO.builder().id(102L).shopId(1001L).name("店铺券B").build()
                ),
                List.of(
                        CouponTemplateDO.builder().id(201L).shopId(0L).name("平台通用券").build()
                )
        );

        Map<Long, CouponTemplateDO> result = CouponTemplateMapper.selectMapByShopGroup(
                couponTemplateMapper, userCoupons);

        verify(couponTemplateMapper, times(2)).selectList(any());
        assertEquals(3, result.size());
        assertEquals("店铺券A", result.get(101L).getName());
        assertEquals("店铺券B", result.get(102L).getName());
        assertEquals("平台通用券", result.get(201L).getName());
    }
}
