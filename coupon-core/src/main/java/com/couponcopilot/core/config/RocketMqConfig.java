package com.couponcopilot.core.config;

import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.Assert;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "coupon.rocketmq", name = "enabled", havingValue = "true")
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
}
