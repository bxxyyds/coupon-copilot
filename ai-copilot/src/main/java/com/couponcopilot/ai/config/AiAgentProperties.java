package com.couponcopilot.ai.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * Agent 循环护栏与下游 coupon-core 地址配置。
 */
@Data
@ConfigurationProperties(prefix = "ai.agent")
public class AiAgentProperties {

    private String coreBaseUrl = "http://127.0.0.1:8081";

    private int maxIterations = 5;

    private int toolTimeoutSeconds = 5;

    private int confirmExpireMinutes = 5;

    private int memoryMaxTurns = 6;

    public String resolveCoreUrl(String path) {
        String base = StringUtils.hasText(coreBaseUrl) ? coreBaseUrl.trim() : "http://127.0.0.1:8081";
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String normalizedPath = path.startsWith("/") ? path : "/" + path;
        return base + normalizedPath;
    }
}
