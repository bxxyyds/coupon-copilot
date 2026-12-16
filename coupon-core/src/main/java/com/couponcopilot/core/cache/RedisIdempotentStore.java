package com.couponcopilot.core.cache;

import com.couponcopilot.common.errorcode.BaseErrorCode;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.common.idempotent.IdempotentResult;
import com.couponcopilot.common.idempotent.IdempotentStore;
import com.couponcopilot.common.idempotent.NoDuplicateSubmitAspect;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.springframework.context.annotation.Import;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@Import(NoDuplicateSubmitAspect.class)
@RequiredArgsConstructor
public class RedisIdempotentStore implements IdempotentStore {
    private static final Duration TTL = Duration.ofHours(24);
    private final RedissonClient redis;
    private final ObjectMapper mapper;

    @Override
    public IdempotentResult find(String key) {
        try {
            String json = redis.<String>getBucket(RedisKeyConstants.SUBMIT_RESULT + key).get();
            return json == null ? null : mapper.readValue(json, IdempotentResult.class);
        } catch (RedisException | JsonProcessingException ex) {
            throw unavailable(ex);
        }
    }

    @Override
    public void save(String key, IdempotentResult result) {
        try {
            redis.<String>getBucket(RedisKeyConstants.SUBMIT_RESULT + key)
                    .set(mapper.writeValueAsString(result), TTL);
        } catch (RedisException | JsonProcessingException ex) {
            throw unavailable(ex);
        }
    }

    @Override
    public Lease tryAcquire(String key, boolean waitForResult) {
        try {
            RLock lock = redis.getLock(RedisKeyConstants.SUBMIT_LOCK + key);
            // 未传 Key 时只拦截同时到达的相同操作，排队后再执行会造成重复写入。
            if (!lock.tryLock(waitForResult ? 2 : 0, TimeUnit.SECONDS)) {
                return null;
            }
            return () -> {
                try {
                    lock.unlock();
                } catch (RedisException | IllegalMonitorStateException ex) {
                    log.warn("Submit lock release failed, digest={}", key, ex);
                }
            };
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ServiceException(BaseErrorCode.SUBMIT_IN_PROGRESS);
        } catch (RedisException ex) {
            throw unavailable(ex);
        }
    }

    private ServiceException unavailable(Exception ex) {
        log.warn("Idempotent store unavailable", ex);
        return new ServiceException("防重服务暂不可用，请稍后重试");
    }
}
