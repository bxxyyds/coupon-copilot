package com.couponcopilot.core.mq.consumer;

import com.couponcopilot.core.dao.entity.CouponDelayTaskDO;
import com.couponcopilot.core.mq.model.CouponTemplateCloseEvent;
import com.couponcopilot.core.mq.model.UserCouponExpireEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.message.MessageExt;

import java.io.IOException;
import java.util.List;

@Slf4j
@RequiredArgsConstructor
public class CouponDelayConsumer implements MessageListenerConcurrently {
    private final ObjectMapper mapper;
    private final CouponDelayMessageHandler handler;

    @Override
    public ConsumeConcurrentlyStatus consumeMessage(List<MessageExt> messages, ConsumeConcurrentlyContext context) {
        for (MessageExt message : messages) {
            try {
                dispatch(message);
            } catch (Exception ex) {
                log.error("Retry delay key={}, attempt={}", message.getKeys(), message.getReconsumeTimes(), ex);
                return ConsumeConcurrentlyStatus.RECONSUME_LATER;
            }
        }
        return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
    }

    private void dispatch(MessageExt message) throws IOException {
        String key = message.getKeys();
        switch (message.getTags()) {
            case CouponDelayTaskDO.TEMPLATE -> {
                CouponTemplateCloseEvent event = mapper.readValue(message.getBody(), CouponTemplateCloseEvent.class);
                if (event.templateId() == null || event.shopId() == null || !event.key().equals(key)) {
                    throw new IllegalArgumentException("模板关闭消息不完整或业务键不符");
                }
                handler.close(key, event);
            }
            case CouponDelayTaskDO.USER -> {
                UserCouponExpireEvent event = mapper.readValue(message.getBody(), UserCouponExpireEvent.class);
                if (event.userCouponId() == null || event.userId() == null || !event.key().equals(key)) {
                    throw new IllegalArgumentException("用户券过期消息不完整或业务键不符");
                }
                handler.expire(key, event);
            }
            default -> throw new IllegalArgumentException("未知定时消息标签");
        }
    }
}
