package com.couponcopilot.ai.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * Embedding 向量化服务配置（兼容本地 Ollama /v1/embeddings 与云端 OpenAI 兼容接口）。
 */
@Data
@ConfigurationProperties(prefix = "ai.embedding")
public class AiEmbeddingProperties {

    private String baseUrl = "http://127.0.0.1:11434/v1";

    private String apiKey = "ollama";

    private String model = "bge-m3";

    private int timeoutSeconds = 30;

    private int batchSize = 16;

    public String resolveEmbeddingsUrl() {
        String normalized = StringUtils.hasText(baseUrl) ? baseUrl.trim() : "";
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.endsWith("/embeddings")) {
            return normalized;
        }
        return normalized + "/embeddings";
    }

    public boolean isConfigured() {
        return StringUtils.hasText(baseUrl) && StringUtils.hasText(model);
    }
}
