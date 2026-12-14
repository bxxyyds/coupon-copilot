package com.couponcopilot.ai.dto.req;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * AI 流式对话请求参数。
 */
@Data
@Schema(description = "AI 流式对话请求")
public class ChatStreamReqDTO {

    @Schema(description = "会话ID（可选，Step 17 起用于关联持久化会话）", example = "sess-demo-001")
    @Size(max = 64, message = "会话ID长度不能超过 64")
    private String sessionId;

    @Schema(description = "用户输入问题", example = "你好，请介绍一下你能帮我做什么")
    @NotBlank(message = "消息内容不能为空")
    @Size(max = 4000, message = "消息内容不能超过 4000 字符")
    private String message;
}
