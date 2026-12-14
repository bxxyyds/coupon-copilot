package com.couponcopilot.ai.controller;

import com.couponcopilot.ai.dto.resp.ChatMessageResp;
import com.couponcopilot.ai.dto.resp.ChatSessionResp;
import com.couponcopilot.ai.service.ChatMemoryService;
import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.result.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * AI 对话会话与历史消息查询控制器。
 */
@Tag(name = "AI 会话记忆")
@RestController
@RequestMapping("/api/ai/sessions")
@RequiredArgsConstructor
public class AiSessionController {

    private final ChatMemoryService chatMemoryService;

    @Operation(summary = "查询我的最近会话列表", description = "按当前 X-User-Id 与 X-Role 查询最近 30 条会话")
    @GetMapping
    public Result<List<ChatSessionResp>> listSessions() {
        return Result.success(chatMemoryService.listUserSessions(UserContext.get()));
    }

    @Operation(summary = "查询会话历史消息", description = "校验会话归属后按时间正序返回历史对话消息")
    @GetMapping("/{sessionId}/messages")
    public Result<List<ChatMessageResp>> listMessages(@PathVariable String sessionId) {
        return Result.success(chatMemoryService.listSessionMessages(sessionId, UserContext.get()));
    }
}
