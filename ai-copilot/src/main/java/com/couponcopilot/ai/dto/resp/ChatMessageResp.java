package com.couponcopilot.ai.dto.resp;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 会话历史消息响应。
 */
@Data
@Builder
public class ChatMessageResp {

    private String id;

    private String role;

    private String content;

    private JsonNode citations;

    private JsonNode toolCalls;

    private LocalDateTime createTime;
}
