package com.couponcopilot.core.mq;

import com.couponcopilot.common.exception.RemoteException;
import com.couponcopilot.core.mq.model.MqSendResult;
import com.couponcopilot.core.mq.producer.AbstractMqProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 手动指定 -Dtest=RocketMqIT 才发送真实消息，运行前参见 docker/rocketmq/README.md。 */
@SpringBootTest(properties = {"coupon.rocketmq.enabled=true", "coupon.rocketmq.consumer-enabled=false",
        "coupon.rocketmq.delay-scan-enabled=false"})
class RocketMqIT {

    record Event(String testId, String message, long timestamp) {}

    @Test
    void verifyDelivery(@Autowired DefaultMQProducer client, @Autowired ObjectMapper mapper) {
        AbstractMqProducer<Event> producer = new AbstractMqProducer<>(client, mapper) {
            protected String topic() { return "cc-mq-test-topic"; }
            protected String tag() { return "producer-test"; }
            protected String key(Event event) { return event.testId(); }
        };
        Event event = new Event("step32-" + UUID.randomUUID(), "生产者验真", System.currentTimeMillis());
        if (Boolean.getBoolean("mq.expectUnavailable")) {
            RemoteException failure = assertThrows(RemoteException.class, () -> producer.send(event));
            assertNotNull(failure.getCause());
            System.out.println(event.testId() + " " + failure.getMessage() + " " + failure.getCause());
            return;
        }
        MqSendResult receipt = producer.send(event);
        System.out.println(receipt);
        assertEquals(SendStatus.SEND_OK, receipt.status());
        assertEquals(event.testId(), receipt.key());
        assertFalse(receipt.msgId().isBlank());
        assertFalse(receipt.offsetMsgId().isBlank());
    }
}
