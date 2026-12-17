package com.couponcopilot.core.config;

import com.couponcopilot.common.idempotent.NoMQDuplicateConsumeAspect;
import com.couponcopilot.core.cache.RedisMqConsumeIdempotentStore;
import com.couponcopilot.core.dao.mapper.CouponDelayTaskMapper;
import com.couponcopilot.core.job.CouponDelayScanJob;
import com.couponcopilot.core.mq.consumer.CouponDelayConsumer;
import com.couponcopilot.core.mq.consumer.CouponDelayMessageHandler;
import com.couponcopilot.core.mq.consumer.CouponRedeemConsumer;
import com.couponcopilot.core.mq.consumer.CouponRedeemMessageHandler;
import com.couponcopilot.core.mq.producer.CouponRedeemProducer;
import com.couponcopilot.core.mq.producer.CouponTemplateCloseProducer;
import com.couponcopilot.core.mq.producer.UserCouponExpireProducer;
import com.couponcopilot.core.service.CouponDelayService;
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
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.Assert;

import java.time.Clock;
import java.time.ZoneId;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "coupon.rocketmq", name = "enabled", havingValue = "true")
@EnableScheduling
@Import({NoMQDuplicateConsumeAspect.class, RedisMqConsumeIdempotentStore.class, CouponRedeemMessageHandler.class,
        CouponTemplateCloseProducer.class, UserCouponExpireProducer.class,
        CouponDelayMessageHandler.class, CouponDelayService.class})
@EnableConfigurationProperties(RocketMqProperties.class)
public class RocketMqConfig {

    @Bean
    public Clock delayClock(RocketMqProperties properties) {
        Assert.hasText(properties.delayTopic(), "定时主题不能为空");
        Assert.isTrue(properties.delayWindowSeconds() > 5 && properties.delayWindowSeconds() <= 259200,
                "定时窗口必须大于 5 秒且不能超过本地 Broker 的 3 天上限");
        return Clock.system(ZoneId.of("Asia/Shanghai"));
    }

    @Bean
    @ConditionalOnProperty(prefix = "coupon.rocketmq", name = "delay-scan-enabled", matchIfMissing = true)
    public CouponDelayScanJob delayScanJob(CouponDelayTaskMapper tasks, CouponDelayService service, Clock clock) {
        return new CouponDelayScanJob(tasks, service, clock);
    }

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
        DefaultMQPushConsumer consumer = newConsumer(properties, properties.consumerGroup());
        consumer.subscribe(properties.redeemTopic(), CouponRedeemProducer.TAG);
        consumer.registerMessageListener(new CouponRedeemConsumer(mapper, handler));
        return consumer;
    }

    @Bean(initMethod = "start", destroyMethod = "shutdown")
    @ConditionalOnProperty(prefix = "coupon.rocketmq", name = "consumer-enabled", matchIfMissing = true)
    public DefaultMQPushConsumer delayConsumer(RocketMqProperties properties, ObjectMapper mapper,
                                               CouponDelayMessageHandler handler) throws MQClientException {
        DefaultMQPushConsumer consumer = newConsumer(properties, properties.delayConsumerGroup());
        consumer.subscribe(properties.delayTopic(), "tpl-close || user-expire");
        consumer.registerMessageListener(new CouponDelayConsumer(mapper, handler));
        return consumer;
    }

    private DefaultMQPushConsumer newConsumer(RocketMqProperties properties, String group) {
        Assert.hasText(group, "消费组不能为空");
        DefaultMQPushConsumer consumer = new DefaultMQPushConsumer(group);
        consumer.setNamesrvAddr(properties.namesrvAddr());
        consumer.setVipChannelEnabled(false);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.setConsumeThreadMin(2);
        consumer.setConsumeThreadMax(4);
        consumer.setConsumeMessageBatchMaxSize(1);
        return consumer;
    }
}
