package com.couponcopilot.core.mq;

import com.couponcopilot.common.exception.RemoteException;
import com.couponcopilot.core.mq.exception.MqSendException;
import com.couponcopilot.core.mq.model.CouponRedeemEvent;
import com.couponcopilot.core.mq.producer.CouponRedeemProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.common.ClientErrorCode;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.message.Message;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CouponRedeemProducerTest {
    private final DefaultMQProducer client = mock(DefaultMQProducer.class);
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final CouponRedeemProducer producer = new CouponRedeemProducer(client, mapper, "redeem-topic");

    static CouponRedeemEvent event() {
        LocalDateTime now = LocalDateTime.now();
        return new CouponRedeemEvent(99L, 7L, 0L, 123L, 2, now, now.minusDays(1), now.plusDays(1));
    }

    @Test
    void onlyClassifiesMissingRouteBeforeSendAsUnsent() throws Exception {
        CouponRedeemEvent event = event();
        MQClientException missing = new MQClientException("no route", null);
        missing.setResponseCode(ClientErrorCode.NOT_FOUND_TOPIC_EXCEPTION);
        when(client.send(any(Message.class))).thenAnswer(invocation -> {
            Message message = invocation.getArgument(0);
            assertEquals("redeem-topic", message.getTopic());
            assertEquals("async-save", message.getTags());
            assertEquals("redeem:99", message.getKeys());
            assertEquals(event, mapper.readValue(message.getBody(), CouponRedeemEvent.class));
            throw missing;
        });
        assertThrows(MqSendException.class, () -> producer.send(event));
    }

    @Test
    void timeoutIsNotProofOfNonDelivery() throws Exception {
        MQClientException timeout = new MQClientException("timeout", null);
        timeout.setResponseCode(ClientErrorCode.ACCESS_BROKER_TIMEOUT);
        when(client.send(any(Message.class))).thenThrow(timeout);
        assertThrowsExactly(RemoteException.class, () -> producer.send(event()));
    }
}
