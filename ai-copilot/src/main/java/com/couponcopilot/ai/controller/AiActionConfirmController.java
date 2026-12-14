package com.couponcopilot.ai.controller;

import com.couponcopilot.ai.dto.resp.AiActionConfirmResp;
import com.couponcopilot.ai.service.AiActionConfirmService;
import com.couponcopilot.common.result.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 高危写操作人工确认（HITL）控制器。
 */
@Tag(name = "AI 人工确认(HITL)")
@RestController
@RequestMapping("/api/ai/action")
@RequiredArgsConstructor
public class AiActionConfirmController {

    private final AiActionConfirmService confirmService;

    @Operation(summary = "确认执行高危写操作", description = "校验归属与时效后通过 CAS 抢占执行落库参数，连点两次仅执行一次")
    @PostMapping("/{actionId}/confirm")
    public Result<AiActionConfirmResp> confirm(@PathVariable Long actionId) {
        return Result.success(confirmService.confirmAction(actionId));
    }

    @Operation(summary = "拒绝/取消高危写操作", description = "将待确认操作置为 REJECTED，不再执行")
    @PostMapping("/{actionId}/reject")
    public Result<AiActionConfirmResp> reject(@PathVariable Long actionId) {
        return Result.success(confirmService.rejectAction(actionId));
    }
}
