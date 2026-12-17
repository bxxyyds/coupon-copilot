package com.couponcopilot.core.mq.producer;

import com.couponcopilot.core.config.RocketMqProperties;
import com.couponcopilot.core.dao.entity.CouponDelayTaskDO;
import com.couponcopilot.core.mq.model.UserCouponExpireEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.producer.DefaultMQProducer;

public class UserCouponExpireProducer extends AbstractMqProducer<UserCouponExpireEvent> {
    private final String topic;

    public UserCouponExpireProducer(DefaultMQProducer client, ObjectMapper mapper, RocketMqProperties properties) {
        super(client, mapper);
        this.topic = properties.delayTopic();
    }

    @Override
    protected String topic() { return topic; }

    @Override
    protected String tag() { return CouponDelayTaskDO.USER; }

    @Override
    protected String key(UserCouponExpireEvent event) { return event.key(); }

    public void schedule(UserCouponExpireEvent event, long deliverTimeMs) {
        send(event, deliverTimeMs);
    }
}
