package com.couponcopilot.ai.dao.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * AI 全链路执行观测记录实体（t_ai_trace_log）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("t_ai_trace_log")
public class AiTraceLogDO {

    @TableId(type = IdType.INPUT)
    private String traceId;

    private String sessionId;

    private Long userId;

    private String rawQuery;

    private String rewriteQuery;

    private String intent;

    private String ragHitsJson;

    private String mcpCallsJson;

    private String modelName;

    private Integer firstTokenMs;

    private Integer totalMs;

    private Integer promptTokens;

    private Integer completionTokens;

    private String status;

    private String errorMsg;

    private LocalDateTime createTime;
}
