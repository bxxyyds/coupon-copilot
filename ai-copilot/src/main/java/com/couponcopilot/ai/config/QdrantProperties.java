package com.couponcopilot.ai.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * Qdrant 向量数据库 REST 连接配置。
 */
@Data
@ConfigurationProperties(prefix = "ai.qdrant")
public class QdrantProperties {

    private String baseUrl = "http://127.0.0.1:6333";

    private String collectionName = "kb_chunk_vec";

    private int timeoutSeconds = 15;

    public String normalizedBaseUrl() {
        String normalized = StringUtils.hasText(baseUrl) ? baseUrl.trim() : "";
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }
}
