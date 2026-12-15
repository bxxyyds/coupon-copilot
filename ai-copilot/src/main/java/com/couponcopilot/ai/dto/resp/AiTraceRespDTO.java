package com.couponcopilot.ai.dto.resp;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 单次对话全链路 Trace 详情响应 DTO。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiTraceRespDTO {

    private String traceId;

    private String sessionId;

    private String userId;

    private String rawQuery;

    private String rewriteQuery;

    private String intent;

    private JsonNode ragHits;

    private JsonNode mcpCalls;

    private String modelName;

    private Integer firstTokenMs;

    private Integer totalMs;

    private Integer promptTokens;

    private Integer completionTokens;

    private String status;

    private String errorMsg;

    private LocalDateTime createTime;
}
