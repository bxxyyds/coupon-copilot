package com.couponcopilot.core.service.strategy;

import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.common.enums.CouponTypeEnum;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 优惠券算价策略工厂：启动时自动注册全部策略 Bean，按券类型 O(1) 路由。
 */
@Component
public class CouponCalculateStrategyFactory {

    private final Map<CouponTypeEnum, CouponCalculateStrategy> strategyMap;

    public CouponCalculateStrategyFactory(List<CouponCalculateStrategy> strategies) {
        Map<CouponTypeEnum, CouponCalculateStrategy> map = new EnumMap<>(CouponTypeEnum.class);
        if (strategies != null) {
            for (CouponCalculateStrategy strategy : strategies) {
                map.put(strategy.supportedType(), strategy);
            }
        }
        this.strategyMap = Collections.unmodifiableMap(map);
    }

    public CouponCalculateStrategy getStrategy(CouponTypeEnum type) {
        CouponCalculateStrategy strategy = type != null ? strategyMap.get(type) : null;
        if (strategy == null) {
            throw new ServiceException("不支持的优惠券计算类型: " + type);
        }
        return strategy;
    }
}
