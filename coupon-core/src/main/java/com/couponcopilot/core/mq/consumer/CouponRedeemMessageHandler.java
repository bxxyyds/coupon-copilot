package com.couponcopilot.core.mq.consumer;

import com.couponcopilot.common.idempotent.NoMQDuplicateConsume;
import com.couponcopilot.core.cache.CouponRedeemCache;
import com.couponcopilot.core.dao.entity.CouponDelayTaskDO;
import com.couponcopilot.core.mq.model.CouponRedeemEvent;
import com.couponcopilot.core.service.CouponDelayService;
import com.couponcopilot.core.service.CouponRedeemPersistenceService;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class CouponRedeemMessageHandler {
    private final CouponRedeemPersistenceService persistence;
    private final CouponRedeemCache cache;
    private final CouponDelayService delays;

    // 两步都成功后切面才能标记完成。异常交给外层监听器通知 RocketMQ 重试。
    @NoMQDuplicateConsume
    public void consume(String msgKey, CouponRedeemEvent event) {
        persistence.save(event);
        // save 已提交或已核实同一消息。缓存失败交给 MQ 重投，不能回补已提交库存。
        cache.complete(event.templateId(), event.userId(), event.msgId());
        delays.dispatch(CouponDelayTaskDO.user(event.msgId(), event.userId(), event.validEndTime()));
    }
}
