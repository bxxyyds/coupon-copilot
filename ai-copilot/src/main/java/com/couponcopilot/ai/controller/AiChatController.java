package com.couponcopilot.ai.controller;

import com.couponcopilot.ai.dto.req.ChatStreamReqDTO;
import com.couponcopilot.ai.service.AiChatService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * AI 副驾驶对话控制器。
 */
@Tag(name = "AI 对话")
@RestController
@RequestMapping("/api/ai/chat")
@RequiredArgsConstructor
public class AiChatController {

    private final AiChatService aiChatService;

    @Operation(summary = "SSE 流式对话", description = "返回 text/event-stream，依次推送 thinking / delta / done / error 事件")
    @PostMapping("/stream")
    public SseEmitter streamChat(@Valid @RequestBody ChatStreamReqDTO req) {
        return aiChatService.streamChat(req);
    }
}
