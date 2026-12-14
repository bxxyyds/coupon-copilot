package com.couponcopilot.ai.tool;

import com.couponcopilot.common.context.UserInfo;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 工具执行上下文：保存服务端解析出的真实身份与链路 TraceId。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolExecutionContext {

    private UserInfo userInfo;

    private String traceId;

    /**
     * 下游写接口透传的唯一幂等键（HITL 确认执行时必填）。
     */
    private String idempotentKey;
}
