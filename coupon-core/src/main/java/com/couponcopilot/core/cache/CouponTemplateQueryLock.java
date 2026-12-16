package com.couponcopilot.core.cache;

import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.dto.resp.CouponTemplateResp;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Slf4j
@Component
@RequiredArgsConstructor
public class CouponTemplateQueryLock {
    private final RedissonClient redis;

    public CouponTemplateResp execute(Long templateId, Supplier<CouponTemplateResp> recheckAndLoad,
                                      Supplier<CouponTemplateResp> cacheOnly) {
        RLock lock;
        boolean acquired;
        try {
            lock = redis.getLock(RedisKeyConstants.TEMPLATE_QUERY_LOCK + templateId);
            // 只限定等待时间，不指定固定租期，由 Redisson 续期。
            acquired = lock.tryLock(3, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ServiceException("等待优惠券查询锁时被中断");
        } catch (RedisException ex) {
            log.warn("Query lock unavailable, falling back to DB, id={}, error={}", templateId, ex.toString());
            return recheckAndLoad.get();
        }

        if (!acquired) {
            return cacheOnly.get();
        }
        // 回源异常应直接向上传递，不能当作加锁失败再执行一次。
        try {
            return recheckAndLoad.get();
        } finally {
            try {
                if (lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            } catch (RedisException | IllegalMonitorStateException ex) {
                log.warn("Query lock release failed, id={}, error={}", templateId, ex.toString());
            }
        }
    }
}
