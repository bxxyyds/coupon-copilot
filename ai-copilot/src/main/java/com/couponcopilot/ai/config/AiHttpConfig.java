package com.couponcopilot.ai.config;

import okhttp3.OkHttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * AI 服务 HTTP 客户端与 SSE 异步线程池配置。
 */
@Configuration
public class AiHttpConfig {

    @Bean(name = "llmOkHttpClient")
    public OkHttpClient llmOkHttpClient(AiModelProperties properties) {
        return new OkHttpClient.Builder()
                .connectTimeout(properties.getConnectTimeoutSeconds(), TimeUnit.SECONDS)
                .readTimeout(properties.getReadTimeoutSeconds(), TimeUnit.SECONDS)
                .writeTimeout(properties.getConnectTimeoutSeconds(), TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .build();
    }

    /**
     * 专用于调用 coupon-core 业务工具的 HTTP 客户端，严格限定 5s 超时，与大模型长连接隔离。
     */
    @Bean(name = "toolOkHttpClient")
    public OkHttpClient toolOkHttpClient(AiAgentProperties agentProperties) {
        int timeoutSeconds = Math.max(1, agentProperties.getToolTimeoutSeconds());
        return new OkHttpClient.Builder()
                .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
                .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
                .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .build();
    }

    /**
     * 有界异步线程池：承载 SSE 对话流式调度，拒绝使用 Executors.* 防止无界队列 OOM。
     */
    @Bean(name = "aiSseExecutor", destroyMethod = "shutdown")
    public ThreadPoolExecutor aiSseExecutor() {
        AtomicInteger threadIndex = new AtomicInteger(1);
        ThreadFactory namedFactory = runnable -> {
            Thread thread = new Thread(runnable, "ai-sse-worker-" + threadIndex.getAndIncrement());
            thread.setDaemon(false);
            return thread;
        };
        return new ThreadPoolExecutor(
                4,
                16,
                60L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(100),
                namedFactory,
                new ThreadPoolExecutor.AbortPolicy()
        );
    }
}
