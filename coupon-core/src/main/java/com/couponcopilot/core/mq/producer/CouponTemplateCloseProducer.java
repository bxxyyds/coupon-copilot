package com.couponcopilot.core.mq.producer;

import com.couponcopilot.core.config.RocketMqProperties;
import com.couponcopilot.core.dao.entity.CouponDelayTaskDO;
import com.couponcopilot.core.mq.model.CouponTemplateCloseEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.producer.DefaultMQProducer;

public class CouponTemplateCloseProducer extends AbstractMqProducer<CouponTemplateCloseEvent> {
    private final String topic;

    public CouponTemplateCloseProducer(DefaultMQProducer client, ObjectMapper mapper, RocketMqProperties properties) {
        super(client, mapper);
        this.topic = properties.delayTopic();
    }

    @Override
    protected String topic() { return topic; }

    @Override
    protected String tag() { return CouponDelayTaskDO.TEMPLATE; }

    @Override
    protected String key(CouponTemplateCloseEvent event) { return event.key(); }

    public void schedule(CouponTemplateCloseEvent event, long deliverTimeMs) {
        send(event, deliverTimeMs);
    }
}
