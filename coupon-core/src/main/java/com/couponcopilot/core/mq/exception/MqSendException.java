package com.couponcopilot.core.mq.exception;

import com.couponcopilot.common.exception.RemoteException;

/** 仅在确认客户端还未向 Broker 发送时抛出。 */
public class MqSendException extends RemoteException {
    public MqSendException(Throwable cause) {
        super("消息未发送，请稍后重试", cause, null);
    }
}
