package com.couponcopilot.ai.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * RAG 向量检索与上下文拼装参数配置。
 */
@Data
@ConfigurationProperties(prefix = "ai.rag")
public class AiRagProperties {

    private boolean enabled = true;

    private int topK = 5;

    /**
     * 余弦相似度最低阈值，低于该值视为无关片段过滤。
     */
    private double minScore = 0.35;

    /**
     * 注入到 System Prompt 的参考资料最大字符数，防止撑爆本地模型上下文窗口。
     */
    private int maxContextChars = 2200;

    /**
     * SSE citation 事件中单条摘要片段最大展示字符数。
     */
    private int maxSnippetChars = 220;

    /**
     * 是否开启多轮指代问题改写（Query Rewrite）。
     */
    private boolean rewriteEnabled = true;

    /**
     * 问题改写超时时间（秒），超时后降级回退原问题检索（本地 Ollama 切换 bge-m3 与 qwen3.5:9b 需留足加载缓冲）。
     */
    private int rewriteTimeoutSeconds = 15;

    /**
     * 改写时最多参考的历史消息条数（默认 4 条 = 最近 2 轮）。
     */
    private int rewriteHistoryMessages = 4;
}
