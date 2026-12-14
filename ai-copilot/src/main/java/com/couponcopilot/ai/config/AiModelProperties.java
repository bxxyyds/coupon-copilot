package com.couponcopilot.ai.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * 主大模型连接与流式调用参数配置（敏感 Key 由环境变量或本地 .env 注入）。
 */
@Data
@ConfigurationProperties(prefix = "ai.model")
public class AiModelProperties {

    private String baseUrl = "https://api.deepseek.com/v1";

    private String apiKey;

    private String model = "deepseek-chat";

    private int connectTimeoutSeconds = 10;

    private int readTimeoutSeconds = 60;

    private long sseTimeoutMs = 120_000L;

    private Double temperature = 0.7;

    private Integer maxTokens;

    /**
     * 可选推理强度（OpenAI 标准参数，如 none/low/medium/high；本地 Ollama Qwen3/3.5 设为 none 可关闭思考模式大幅提速）。
     */
    private String reasoningEffort;

    /**
     * 规范化拼接 OpenAI 兼容的 /chat/completions 接口地址。
     */
    public String resolveChatCompletionsUrl() {
        String normalized = StringUtils.hasText(baseUrl) ? baseUrl.trim() : "";
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.endsWith("/chat/completions")) {
            return normalized;
        }
        return normalized + "/chat/completions";
    }

    /**
     * 判断模型调用所需的基础配置（地址、密钥、模型名）是否齐全。
     */
    public boolean isConfigured() {
        return StringUtils.hasText(baseUrl)
                && StringUtils.hasText(apiKey)
                && StringUtils.hasText(model);
    }
}
