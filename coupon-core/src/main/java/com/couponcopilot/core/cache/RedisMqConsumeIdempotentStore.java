package com.couponcopilot.core.cache;

import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.common.idempotent.MqConsumeIdempotentStore;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

@RequiredArgsConstructor
public class RedisMqConsumeIdempotentStore implements MqConsumeIdempotentStore {
    private static final String ACQUIRE = script("acquire");
    private static final String FINISH = script("finish");
    private static final String TTL_SECONDS = "600";
    private final RedissonClient redis;

    @Override
    public State acquire(String key, String owner) {
        long result = eval(ACQUIRE, key, owner, TTL_SECONDS);
        if (result == 2) return State.ACQUIRED;
        if (result == 1) return State.DONE;
        if (result == 0) return State.BUSY;
        throw new ServiceException("消息幂等状态异常");
    }

    @Override
    public void complete(String key, String owner) {
        if (eval(FINISH, key, owner, "complete", TTL_SECONDS) != 1) {
            throw new ServiceException("消息占位已失效，无法确认完成");
        }
    }

    @Override
    public void release(String key, String owner) {
        eval(FINISH, key, owner, "release", TTL_SECONDS);
    }

    private long eval(String script, String key, String... args) {
        // 幂等切面比处理器先运行，必须在第一次 Redis 调用前检查。
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new ServiceException("禁止在数据库事务中操作 MQ 消费幂等键");
        }
        try {
            return redis.getScript().<Long>eval(RScript.Mode.READ_WRITE, script, RScript.ReturnType.LONG,
                    List.of(RedisKeyConstants.MQ_STATE + key, RedisKeyConstants.MQ_OWNER + key), (Object[]) args);
        } catch (RedisException ex) {
            throw new ServiceException("消息幂等服务暂不可用", ex, null);
        }
    }

    private static String script(String name) {
        try {
            return new ClassPathResource("lua/mq-consume-" + name + ".lua").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
