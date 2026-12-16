package com.couponcopilot.common.idempotent;

import com.couponcopilot.common.exception.ServiceException;
import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.util.StringUtils;

import java.util.UUID;

@Aspect
@RequiredArgsConstructor
public class NoMQDuplicateConsumeAspect {
    private final MqConsumeIdempotentStore store;

    @Around("@annotation(com.couponcopilot.common.idempotent.NoMQDuplicateConsume)")
    public Object around(ProceedingJoinPoint point) throws Throwable {
        Object[] args = point.getArgs();
        if (((MethodSignature) point.getSignature()).getReturnType() != void.class
                || args.length == 0 || !(args[0] instanceof String key) || !StringUtils.hasText(key)) {
            throw new ServiceException("消费方法必须返回 void，首参必须是非空消息键");
        }

        // 每次尝试都使用新令牌，超时的旧线程不能修改新线程的占位。
        String owner = UUID.randomUUID().toString();
        switch (store.acquire(key, owner)) {
            case DONE -> { return null; }
            case BUSY -> throw new ServiceException("消息仍在处理中，请稍后重试");
            case ACQUIRED -> {
                try {
                    point.proceed();
                    store.complete(key, owner);
                } catch (Throwable failure) {
                    try {
                        store.release(key, owner);
                    } catch (RuntimeException cleanup) {
                        failure.addSuppressed(cleanup);
                    }
                    throw failure;
                }
            }
        }
        return null;
    }
}
