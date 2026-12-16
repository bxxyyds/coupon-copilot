package com.couponcopilot.common.idempotent;

public interface MqConsumeIdempotentStore {
    enum State { ACQUIRED, BUSY, DONE }

    State acquire(String key, String owner);

    void complete(String key, String owner);

    void release(String key, String owner);
}
