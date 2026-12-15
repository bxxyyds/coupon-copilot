package com.couponcopilot.ai;

import com.couponcopilot.ai.config.AiAgentProperties;
import com.couponcopilot.ai.config.AiEmbeddingProperties;
import com.couponcopilot.ai.config.AiModelProperties;
import com.couponcopilot.ai.config.AiRagProperties;
import com.couponcopilot.ai.config.QdrantProperties;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * AI 营销副驾驶服务启动类。
 * 显式扫描 com.couponcopilot 根包，复用 coupon-common 的过滤器、拦截器与全局异常处理。
 */
@SpringBootApplication(scanBasePackages = "com.couponcopilot")
@MapperScan("com.couponcopilot.ai.dao.mapper")
@EnableConfigurationProperties({
        AiModelProperties.class,
        AiAgentProperties.class,
        AiEmbeddingProperties.class,
        QdrantProperties.class,
        AiRagProperties.class
})
public class AiCopilotApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiCopilotApplication.class, args);
    }
}
