package com.couponcopilot.core.mq.model;

import org.apache.rocketmq.client.producer.SendStatus;

/** 客户端消息 ID 和 Broker 物理消息 ID 都保留，方便按不同方式回查。 */
public record MqSendResult(String topic, String tag, String key, SendStatus status,
                           String msgId, String offsetMsgId, String brokerName,
                           int queueId, long queueOffset) {
}
