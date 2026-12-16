package com.couponcopilot.core.mq;

import com.couponcopilot.common.exception.RemoteException;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.mq.model.MqSendResult;
import com.couponcopilot.core.mq.producer.AbstractMqProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.common.message.MessageQueue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AbstractMqProducerTest {

    record Event(String id, Object text) {}

    private final DefaultMQProducer client = mock(DefaultMQProducer.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final Event event = new Event("test-1", "中文");
    private final AbstractMqProducer<Event> producer = new AbstractMqProducer<>(client, mapper) {
        protected String topic() { return "test-topic"; }
        protected String tag() { return "test-tag"; }
        protected String key(Event value) { return value.id(); }
    };

    @Test
    void sendsJsonAndReturnsReceipt() throws Exception {
        SendResult receipt = new SendResult(SendStatus.SEND_OK, "id", "physical",
                new MessageQueue("test-topic", "broker", 2), 17L);
        when(client.send(any(Message.class))).thenReturn(receipt);

        MqSendResult result = producer.send(event);

        ArgumentCaptor<Message> sent = ArgumentCaptor.forClass(Message.class);
        verify(client).send(sent.capture());
        Message message = sent.getValue();
        assertEquals("test-topic", message.getTopic());
        assertEquals("test-tag", message.getTags());
        assertEquals("test-1", message.getKeys());
        assertEquals(event, mapper.readValue(message.getBody(), Event.class));
        assertEquals(new MqSendResult("test-topic", "test-tag", "test-1",
                SendStatus.SEND_OK, "id", "physical", "broker", 2, 17L), result);
    }

    @Test
    void rejectsInvalidInputBeforeSending() {
        assertThrows(ServiceException.class, () -> producer.send(null));
        assertThrows(ServiceException.class, () -> producer.send(new Event(" ", "text")));
        assertThrows(ServiceException.class, () -> producer.send(new Event("a b", "text")));
        assertThrows(ServiceException.class, () -> producer.send(new Event("id", new Object())));
        verifyNoInteractions(client);
    }

    @Test
    void blocksSendingInsideTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThrows(ServiceException.class, () -> producer.send(event));
            verifyNoInteractions(client);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @ParameterizedTest
    @EnumSource(value = SendStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "SEND_OK")
    void rejectsUnconfirmedStatus(SendStatus status) throws Exception {
        SendResult receipt = new SendResult();
        receipt.setSendStatus(status);
        when(client.send(any(Message.class))).thenReturn(receipt);
        RemoteException failure = assertThrows(RemoteException.class, () -> producer.send(event));
        assertTrue(failure.getMessage().contains(status.name()));
    }

    @Test
    void preservesCauseWithoutRetry() throws Exception {
        MQClientException cause = new MQClientException("offline", null);
        when(client.send(any(Message.class))).thenThrow(cause);
        assertSame(cause, assertThrows(RemoteException.class, () -> producer.send(event)).getCause());
        verify(client).send(any(Message.class));
    }

    @Test
    void restoresInterruptFlag() throws Exception {
        when(client.send(any(Message.class))).thenThrow(new InterruptedException());
        try {
            assertThrows(RemoteException.class, () -> producer.send(event));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }
}
