package com.couponcopilot.ai.controller;

import com.couponcopilot.ai.config.AiModelProperties;
import com.couponcopilot.ai.dto.resp.AiHealthResp;
import com.couponcopilot.common.result.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

/**
 * AI 服务健康检查控制器。
 */
@Tag(name = "AI 系统检查")
@RestController
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class AiHealthController {

    private final AiModelProperties properties;

    @Operation(summary = "健康检查", description = "验证 ai-copilot 启动状态、模型配置情况与 TraceId 链路追踪")
    @GetMapping("/health")
    public Result<AiHealthResp> health() {
        return Result.success(AiHealthResp.builder()
                .service("ai-copilot")
                .status("UP")
                .model(properties.getModel())
                .configured(properties.isConfigured())
                .serverTime(LocalDateTime.now())
                .build());
    }
}
