package com.couponcopilot.common.idempotent;

public interface IdempotentStore {
    IdempotentResult find(String key);

    void save(String key, IdempotentResult result);

    /** 返回 null 表示其他线程仍在执行。 */
    Lease tryAcquire(String key, boolean waitForResult);

    interface Lease extends AutoCloseable {
        @Override
        void close();
    }
}
