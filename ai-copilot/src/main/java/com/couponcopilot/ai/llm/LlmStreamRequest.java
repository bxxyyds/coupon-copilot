package com.couponcopilot.ai.llm;

import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 发起大模型流式对话的入参对象（支持可选 Function Calling tools 列表）。
 */
@Data
@Builder
public class LlmStreamRequest {

    private List<ChatMessage> messages;

    private Double temperature;

    private Integer maxTokens;

    private List<Map<String, Object>> tools;
}
