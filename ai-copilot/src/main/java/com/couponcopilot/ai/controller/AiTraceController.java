package com.couponcopilot.ai.controller;

import com.couponcopilot.ai.dto.resp.AiTraceRespDTO;
import com.couponcopilot.ai.service.AiTraceLogService;
import com.couponcopilot.common.result.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 全链路 Trace 查询接口。
 */
@Tag(name = "AI 链路观测", description = "按 traceId 查询单次对话的意图、改写、召回、工具、耗时与 Token")
@RestController
@RequestMapping("/api/ai/trace")
@RequiredArgsConstructor
public class AiTraceController {

    private final AiTraceLogService aiTraceLogService;

    @Operation(summary = "查询单次对话完整 Trace 详情")
    @GetMapping("/{traceId}")
    public Result<AiTraceRespDTO> getTrace(@PathVariable("traceId") String traceId) {
        return Result.success(aiTraceLogService.getByTraceId(traceId));
    }
}
