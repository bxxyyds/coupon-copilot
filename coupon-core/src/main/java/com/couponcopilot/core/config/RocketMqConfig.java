package com.couponcopilot.core.config;

import com.couponcopilot.common.idempotent.NoMQDuplicateConsumeAspect;
import com.couponcopilot.core.cache.RedisMqConsumeIdempotentStore;
import com.couponcopilot.core.mq.consumer.CouponRedeemConsumer;
import com.couponcopilot.core.mq.consumer.CouponRedeemMessageHandler;
import com.couponcopilot.core.mq.producer.CouponRedeemProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.util.Assert;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "coupon.rocketmq", name = "enabled", havingValue = "true")
@Import({NoMQDuplicateConsumeAspect.class, RedisMqConsumeIdempotentStore.class, CouponRedeemMessageHandler.class})
@EnableConfigurationProperties(RocketMqProperties.class)
public class RocketMqConfig {

    @Bean(initMethod = "start", destroyMethod = "shutdown")
    public DefaultMQProducer rocketMqProducer(RocketMqProperties properties) {
        Assert.hasText(properties.namesrvAddr(), "NameServer 地址不能为空");
        Assert.hasText(properties.producerGroup(), "生产者组不能为空");
        Assert.isTrue(properties.sendTimeoutMs() > 0, "发送超时必须为正数");

        DefaultMQProducer producer = new DefaultMQProducer(properties.producerGroup());
        producer.setNamesrvAddr(properties.namesrvAddr());
        producer.setVipChannelEnabled(false);
        producer.setSendMsgTimeout(properties.sendTimeoutMs());
        // 超时也可能已写入，本步不自动重发。
        producer.setRetryTimesWhenSendFailed(0);
        producer.setRetryAnotherBrokerWhenNotStoreOK(false);
        return producer;
    }

    @Bean
    public CouponRedeemProducer redeemProducer(DefaultMQProducer client, ObjectMapper mapper,
                                                RocketMqProperties properties) {
        Assert.hasText(properties.redeemTopic(), "领券主题不能为空");
        return new CouponRedeemProducer(client, mapper, properties.redeemTopic());
    }

    @Bean(initMethod = "start", destroyMethod = "shutdown")
    @ConditionalOnProperty(prefix = "coupon.rocketmq", name = "consumer-enabled", matchIfMissing = true)
    public DefaultMQPushConsumer redeemConsumer(RocketMqProperties properties, ObjectMapper mapper,
                                                CouponRedeemMessageHandler handler) throws MQClientException {
        Assert.hasText(properties.consumerGroup(), "领券消费组不能为空");
        DefaultMQPushConsumer consumer = new DefaultMQPushConsumer(properties.consumerGroup());
        consumer.setNamesrvAddr(properties.namesrvAddr());
        consumer.setVipChannelEnabled(false);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setConsumeThreadMin(2);
        consumer.setConsumeThreadMax(4);
        consumer.setConsumeMessageBatchMaxSize(1);
        consumer.subscribe(properties.redeemTopic(), CouponRedeemProducer.TAG);
        consumer.registerMessageListener(new CouponRedeemConsumer(mapper, handler));
        return consumer;
    }
}
