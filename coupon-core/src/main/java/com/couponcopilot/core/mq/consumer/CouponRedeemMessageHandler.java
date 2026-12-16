package com.couponcopilot.core.mq.consumer;

import com.couponcopilot.common.idempotent.NoMQDuplicateConsume;
import com.couponcopilot.core.cache.CouponRedeemCache;
import com.couponcopilot.core.mq.model.CouponRedeemEvent;
import com.couponcopilot.core.service.CouponRedeemPersistenceService;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class CouponRedeemMessageHandler {
    private final CouponRedeemPersistenceService persistence;
    private final CouponRedeemCache cache;

    // 两步都成功后切面才能标记完成。异常交给外层监听器通知 RocketMQ 重试。
    @NoMQDuplicateConsume
    public void consume(String msgKey, CouponRedeemEvent event) {
        persistence.save(event);
        cache.complete(event.templateId(), event.userId(), event.msgId());
    }
}
