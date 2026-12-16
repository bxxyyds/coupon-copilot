package com.couponcopilot.core.mq;

import com.couponcopilot.core.mq.consumer.CouponRedeemConsumer;
import com.couponcopilot.core.mq.model.CouponRedeemEvent;
import com.couponcopilot.core.mq.consumer.CouponRedeemMessageHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.common.message.MessageExt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class CouponRedeemConsumerTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final CouponRedeemMessageHandler handler = mock(CouponRedeemMessageHandler.class);
    private final CouponRedeemConsumer consumer = new CouponRedeemConsumer(mapper, handler);
    private final CouponRedeemEvent event = CouponRedeemProducerTest.event();
    private final MessageExt message = new MessageExt();

    @BeforeEach
    void prepare() throws Exception {
        message.setBody(mapper.writeValueAsBytes(event));
        message.setKeys("redeem:99");
    }

    @Test
    void delegatesValidatedMessage() {
        assertEquals(CONSUME_SUCCESS, consumer.consumeMessage(List.of(message), null));
        verify(handler).consume("redeem:99", event);
    }

    @Test
    void requestsRetryOnProcessingFailure() {
        doThrow(new IllegalStateException("db down")).when(handler).consume("redeem:99", event);
        assertEquals(RECONSUME_LATER, consumer.consumeMessage(List.of(message), null));
    }

    @Test
    void refusesMismatchedKey() {
        message.setKeys("redeem:98");
        assertEquals(RECONSUME_LATER, consumer.consumeMessage(List.of(message), null));
        verifyNoInteractions(handler);
    }
}
