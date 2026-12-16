package com.couponcopilot.core.mq.consumer;

import com.couponcopilot.core.cache.CouponRedeemCache;
import com.couponcopilot.core.mq.model.CouponRedeemEvent;
import com.couponcopilot.core.service.CouponRedeemPersistenceService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.message.MessageExt;

import java.util.List;

@Slf4j
@RequiredArgsConstructor
public class CouponRedeemConsumer implements MessageListenerConcurrently {
    private final ObjectMapper mapper;
    private final CouponRedeemPersistenceService persistence;
    private final CouponRedeemCache cache;

    @Override
    public ConsumeConcurrentlyStatus consumeMessage(List<MessageExt> messages, ConsumeConcurrentlyContext context) {
        for (MessageExt message : messages) {
            try {
                CouponRedeemEvent event = mapper.readValue(message.getBody(), CouponRedeemEvent.class);
                if (event.msgId() == null || !("redeem:" + event.msgId()).equals(message.getKeys())
                        || event.userId() == null || event.shopId() == null || event.templateId() == null
                        || event.receiveCount() < 1 || event.receiveTime() == null
                        || event.validStartTime() == null || event.validEndTime() == null) {
                    throw new IllegalArgumentException("领券消息字段不完整或业务键不符");
                }
                persistence.save(event);
                cache.complete(event.templateId(), event.userId(), event.msgId());
            } catch (Exception ex) {
                log.error("Retry redeem key={}, attempt={}", message.getKeys(), message.getReconsumeTimes(), ex);
                return ConsumeConcurrentlyStatus.RECONSUME_LATER;
            }
        }
        return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
    }
}
