package com.couponcopilot.core.mq;

import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.cache.CouponRedeemCache;
import com.couponcopilot.core.dao.entity.CouponTemplateDO;
import com.couponcopilot.core.dao.mapper.CouponTemplateMapper;
import com.couponcopilot.core.dao.mapper.UserCouponMapper;
import com.couponcopilot.core.mq.consumer.CouponDelayConsumer;
import com.couponcopilot.core.mq.consumer.CouponDelayMessageHandler;
import com.couponcopilot.core.mq.model.CouponTemplateCloseEvent;
import com.couponcopilot.core.mq.model.UserCouponExpireEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.common.message.MessageExt;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CouponDelayConsumerTest {
    private final CouponTemplateMapper templates = mock(CouponTemplateMapper.class);
    private final UserCouponMapper users = mock(UserCouponMapper.class);
    private final CouponRedeemCache cache = mock(CouponRedeemCache.class);
    private final CouponDelayMessageHandler handler = new CouponDelayMessageHandler(templates, users, cache);
    private final ObjectMapper mapper = new ObjectMapper();
    private final CouponDelayConsumer consumer = new CouponDelayConsumer(mapper, handler);

    @Test
    void earlyDeliveryRetriesWithoutClosingOrMarkingComplete() {
        when(templates.selectOne(any())).thenReturn(CouponTemplateDO.builder().status(0).build());
        when(users.exists(any())).thenReturn(true);
        assertThrows(ServiceException.class, () -> handler.close("tpl_close:8", new CouponTemplateCloseEvent(8L, 0L)));
        assertThrows(ServiceException.class, () -> handler.expire("user_expire:9", new UserCouponExpireEvent(9L, 7L)));
        verifyNoInteractions(cache);
    }

    @Test
    void retriesCacheSyncWhenDatabaseAlreadyClosed() {
        when(templates.selectOne(any())).thenReturn(CouponTemplateDO.builder().status(1).build());
        handler.close("tpl_close:8", new CouponTemplateCloseEvent(8L, 0L));
        verify(cache).terminate(8L);
    }

    @Test
    void verifiesKeyBeforeConsuming() throws Exception {
        MessageExt message = new MessageExt();
        message.setTags("user-expire");
        message.setKeys("user_expire:10");
        message.setBody(mapper.writeValueAsBytes(new UserCouponExpireEvent(9L, 7L)));
        assertEquals(RECONSUME_LATER, consumer.consumeMessage(List.of(message), null));
        verifyNoInteractions(users);
        message.setKeys("user_expire:9");
        when(users.expireIfDue(7L, 9L)).thenReturn(1);
        assertEquals(CONSUME_SUCCESS, consumer.consumeMessage(List.of(message), null));
        verify(users).expireIfDue(7L, 9L);
    }
}
