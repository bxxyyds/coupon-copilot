package com.couponcopilot.core.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("coupon.rocketmq")
public record RocketMqProperties(String namesrvAddr, String producerGroup, int sendTimeoutMs,
                                 String redeemTopic, String consumerGroup,
                                 String delayTopic, String delayConsumerGroup, int delayWindowSeconds) {
}
