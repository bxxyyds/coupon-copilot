package com.couponcopilot.core.mq.producer;

import com.couponcopilot.core.mq.model.CouponRedeemEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.producer.DefaultMQProducer;

public class CouponRedeemProducer extends AbstractMqProducer<CouponRedeemEvent> {
    public static final String TAG = "async-save";
    private final String topic;

    public CouponRedeemProducer(DefaultMQProducer client, ObjectMapper mapper, String topic) {
        super(client, mapper);
        this.topic = topic;
    }

    @Override
    protected String topic() { return topic; }

    @Override
    protected String tag() { return TAG; }

    @Override
    protected String key(CouponRedeemEvent event) { return "redeem:" + event.msgId(); }
}
