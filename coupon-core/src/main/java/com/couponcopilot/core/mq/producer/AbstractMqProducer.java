package com.couponcopilot.core.mq.producer;

import com.couponcopilot.common.exception.RemoteException;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.mq.exception.MqSendException;
import com.couponcopilot.core.mq.model.MqSendResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.apache.rocketmq.client.common.ClientErrorCode;
import org.apache.rocketmq.client.exception.MQBrokerException;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.common.message.MessageQueue;
import org.apache.rocketmq.remoting.exception.RemotingException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

@RequiredArgsConstructor
public abstract class AbstractMqProducer<T> {

    private final DefaultMQProducer producer;
    private final ObjectMapper objectMapper;

    protected abstract String topic();

    protected abstract String tag();

    /** 同一业务事件使用稳定的查询键，RocketMQ 不会根据它自动去重。 */
    protected abstract String key(T event);

    public final MqSendResult send(T event) {
        return send(event, 0);
    }

    /** 0 表示普通消息，正数为 RocketMQ 目标投递时间戳（毫秒）。 */
    protected final MqSendResult send(T event, long deliverTimeMs) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new ServiceException("禁止在数据库事务中发送 MQ 消息");
        }
        if (event == null) {
            throw new ServiceException("MQ 消息不能为空");
        }
        String topic = topic();
        String tag = tag();
        String key = key(event);
        if (!StringUtils.hasText(topic) || !StringUtils.hasText(tag)
                || !StringUtils.hasText(key) || key.chars().anyMatch(Character::isWhitespace)) {
            throw new ServiceException("MQ 主题、标签和键不能为空，键不能包含空白字符");
        }

        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(event);
        } catch (JsonProcessingException e) {
            throw new ServiceException("MQ 消息序列化失败", e, null);
        }

        SendResult result;
        try {
            Message message = new Message(topic, tag, key, body);
            if (deliverTimeMs > 0) {
                message.setDeliverTimeMs(deliverTimeMs);
            }
            result = producer.send(message);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("MQ 发送中断，投递结果未知", e, null);
        } catch (MQClientException | MQBrokerException | RemotingException e) {
            // 无路由发生在选择队列前。包装的发送超时仍按结果未知处理。
            if (e instanceof MQClientException client && client.getCause() == null
                    && (client.getResponseCode() == ClientErrorCode.NOT_FOUND_TOPIC_EXCEPTION
                    || client.getResponseCode() == ClientErrorCode.NO_NAME_SERVER_EXCEPTION)) {
                throw new MqSendException(client);
            }
            throw new RemoteException("MQ 发送未获确认，需按业务键核查", e, null);
        }

        // 刷盘超时等回执不能视作成功，也不能推断消息一定丢失。
        if (result == null || result.getSendStatus() != SendStatus.SEND_OK) {
            throw new RemoteException("MQ 发送未获确认，状态为 " +
                    (result == null ? "无回执" : result.getSendStatus()));
        }
        MessageQueue queue = result.getMessageQueue();
        return new MqSendResult(topic, tag, key, result.getSendStatus(), result.getMsgId(),
                result.getOffsetMsgId(), queue.getBrokerName(), queue.getQueueId(), result.getQueueOffset());
    }
}
