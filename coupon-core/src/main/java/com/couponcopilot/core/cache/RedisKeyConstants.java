package com.couponcopilot.core.cache;

public final class RedisKeyConstants {
    private RedisKeyConstants() {
    }

    public static final String MQ_STATE = "cc:idem:mq:";
    public static final String MQ_OWNER = "cc:idem:mq-owner:";
    public static final String SUBMIT_LOCK = "cc:idem:submit:";
    public static final String SUBMIT_RESULT = "cc:idem:result:";

    public static final String TEMPLATE_QUERY_LOCK = "cc:lock:tpl:query:";
    public static final String TEMPLATE_BLOOM = "cc:bf:tpl";
    public static final String TEMPLATE_NULL = "cc:tpl:null:";
    public static final String USER_REDEEM_LOCK = "cc:lock:redeem:";
    public static final String REDEEM_PENDING = "cc:redeem:pending:";
    public static final String USER_LIMIT = "cc:user:limit:";
    public static final String TEMPLATE_INFO = "cc:tpl:info:";
}
