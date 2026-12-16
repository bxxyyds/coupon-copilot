package com.couponcopilot.core.mq;

import com.couponcopilot.core.cache.CouponRedeemCache;
import com.couponcopilot.core.mq.consumer.CouponRedeemConsumer;
import com.couponcopilot.core.mq.model.CouponRedeemEvent;
import com.couponcopilot.core.service.CouponRedeemPersistenceService;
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
    private final CouponRedeemPersistenceService persistence = mock(CouponRedeemPersistenceService.class);
    private final CouponRedeemCache cache = mock(CouponRedeemCache.class);
    private final CouponRedeemConsumer consumer = new CouponRedeemConsumer(mapper, persistence, cache);
    private final CouponRedeemEvent event = CouponRedeemProducerTest.event();
    private final MessageExt message = new MessageExt();

    @BeforeEach
    void prepare() throws Exception {
        message.setBody(mapper.writeValueAsBytes(event));
        message.setKeys("redeem:99");
    }

    @Test
    void removesPendingOnlyAfterSave() {
        assertEquals(CONSUME_SUCCESS, consumer.consumeMessage(List.of(message), null));
        var order = inOrder(persistence, cache);
        order.verify(persistence).save(event);
        order.verify(cache).complete(123L, 7L, 99L);
    }

    @Test
    void retainsReservationOnDatabaseFailure() {
        doThrow(new IllegalStateException("db down")).when(persistence).save(event);
        assertEquals(RECONSUME_LATER, consumer.consumeMessage(List.of(message), null));
        verifyNoInteractions(cache);
    }

    @Test
    void refusesMismatchedKey() {
        message.setKeys("redeem:98");
        assertEquals(RECONSUME_LATER, consumer.consumeMessage(List.of(message), null));
        verifyNoInteractions(persistence, cache);
    }
}
