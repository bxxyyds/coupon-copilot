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

    // 领券共享读锁，允许多人并发执行 Lua。缓存重建、增发和下线持有写锁。
    // 这里的锁只协调 Redis 同步边界，库存与限领判断仍在同一段 Lua 内完成。
    public <T> T withStockLock(Long templateId, boolean exclusive, Supplier<T> action) {
        var guard = redis.getReadWriteLock(RedisKeyConstants.TEMPLATE_QUERY_LOCK + templateId);
        return required(exclusive ? guard.writeLock() : guard.readLock(), action);
    }

    public <T> T withUserLock(Long userId, Long templateId, Supplier<T> action) {
        return required(redis.getLock(RedisKeyConstants.USER_REDEEM_LOCK + userId + ":" + templateId), action);
    }

    private <T> T required(RLock lock, Supplier<T> action) {
        try {
            if (!lock.tryLock(3, TimeUnit.SECONDS)) {
                throw new ServiceException("领券服务繁忙，请稍后重试");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ServiceException("领券操作已中断");
        } catch (RedisException ex) {
            log.warn("Stock lock unavailable: {}", ex.toString());
            throw new ServiceException("领券服务暂不可用");
        }
        try {
            return action.get();
        } finally {
            release(lock);
        }
    }

    public CouponTemplateResp execute(Long templateId, Supplier<CouponTemplateResp> recheckAndLoad,
                                      Supplier<CouponTemplateResp> cacheOnly) {
        RLock lock;
        boolean acquired;
        try {
            lock = redis.getReadWriteLock(RedisKeyConstants.TEMPLATE_QUERY_LOCK + templateId).writeLock();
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
            release(lock);
        }
    }

    private void release(RLock lock) {
        try {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        } catch (RedisException | IllegalMonitorStateException ex) {
            log.warn("Lock release failed, key={}, error={}", lock.getName(), ex.toString());
        }
    }
}
