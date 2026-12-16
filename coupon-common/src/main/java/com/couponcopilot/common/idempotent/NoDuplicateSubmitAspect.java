package com.couponcopilot.common.idempotent;

import com.couponcopilot.common.errorcode.BaseErrorCode;
import com.couponcopilot.common.exception.ClientException;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.common.idempotent.IdempotentKeyResolver.Key;
import com.couponcopilot.common.result.Result;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;

import java.lang.reflect.Method;

@Slf4j
@Aspect
public class NoDuplicateSubmitAspect {
    private final IdempotentStore store;
    private final ObjectMapper mapper;
    private final HttpServletRequest request;
    private final IdempotentKeyResolver resolver;

    public NoDuplicateSubmitAspect(IdempotentStore store, ObjectMapper mapper, HttpServletRequest request) {
        this.store = store;
        this.mapper = mapper;
        this.request = request;
        this.resolver = new IdempotentKeyResolver(mapper);
    }

    @Around("@annotation(guard)")
    public Object around(ProceedingJoinPoint point, NoDuplicateSubmit guard) throws Throwable {
        Method method = ((MethodSignature) point.getSignature()).getMethod();
        Key key = resolver.resolve(method, guard.value(), point.getArgs(), request.getHeader(IdempotentKeyResolver.HEADER));
        Result<?> previous = replay(key, method);
        if (previous != null) {
            return previous;
        }

        try (IdempotentStore.Lease lease = store.tryAcquire(key.digest(), key.replayable())) {
            // 等待期间前一个请求可能已经完成，即使超时也最后查一次结果。
            previous = replay(key, method);
            if (previous != null) {
                return previous;
            }
            if (lease == null) {
                throw new ServiceException(BaseErrorCode.SUBMIT_IN_PROGRESS);
            }
            Object response = point.proceed();
            if (key.replayable() && response instanceof Result<?> result && result.isSuccess()) {
                try {
                    store.save(key.digest(), new IdempotentResult(key.requestHash(), mapper.valueToTree(result.getData())));
                } catch (RuntimeException ex) {
                    log.error("Write completed but result cache failed, digest={}", key.digest(), ex);
                    throw new ServiceException(BaseErrorCode.SUBMIT_RESULT_UNKNOWN);
                }
            }
            return response;
        }
    }

    private Result<?> replay(Key key, Method method) {
        if (!key.replayable()) {
            return null;
        }
        IdempotentResult saved = store.find(key.digest());
        if (saved == null) {
            return null;
        }
        if (!key.requestHash().equals(saved.requestHash())) {
            throw new ClientException(BaseErrorCode.IDEMPOTENT_KEY_CONFLICT);
        }
        JavaType resultType = mapper.constructType(method.getGenericReturnType());
        JavaType dataType = resultType.containedTypeOrUnknown(0);
        Object data = mapper.convertValue(saved.data(), dataType);
        return Result.success(data);
    }
}
