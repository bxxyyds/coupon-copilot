package com.couponcopilot.ai.llm;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 发起大模型流式对话的入参对象。
 */
@Data
@Builder
public class LlmStreamRequest {

    private List<ChatMessage> messages;

    private Double temperature;

    private Integer maxTokens;
}
