package com.couponcopilot.ai.service;

import com.couponcopilot.ai.dao.entity.AiTraceLogDO;
import com.couponcopilot.ai.dao.mapper.AiTraceLogMapper;
import com.couponcopilot.ai.dto.resp.AiTraceRespDTO;
import com.couponcopilot.ai.dto.resp.CitationDTO;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.common.errorcode.BaseErrorCode;
import com.couponcopilot.common.exception.ClientException;
import com.couponcopilot.common.exception.ServiceException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * AI 全链路 Trace 观测服务：记录每次对话的改写、意图、召回、工具调用、耗时与 Token，并支持按 traceId 查询。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiTraceLogService {

    private final AiTraceLogMapper traceLogMapper;
    private final ObjectMapper objectMapper;

    /**
     * 容错写入 Trace 记录（作为观测旁路，落库失败仅告警，绝不中断主对话）。
     */
    public void recordTrace(String traceId,
                            String sessionId,
                            Long userId,
                            String rawQuery,
                            String rewriteQuery,
                            String intent,
                            List<CitationDTO> ragHits,
                            List<Map<String, Object>> mcpCalls,
                            String modelName,
                            long firstTokenMs,
                            long totalMs,
                            int promptTokens,
                            int completionTokens,
                            String status,
                            String errorMsg) {
        if (!StringUtils.hasText(traceId)) {
            return;
        }
        try {
            AiTraceLogDO entity = AiTraceLogDO.builder()
                    .traceId(traceId)
                    .sessionId(sessionId)
                    .userId(userId)
                    .rawQuery(rawQuery)
                    .rewriteQuery(rewriteQuery)
                    .intent(intent)
                    .ragHitsJson(toJsonSafely(ragHits))
                    .mcpCallsJson(toJsonSafely(mcpCalls))
                    .modelName(modelName)
                    .firstTokenMs((int) Math.max(0L, Math.min(Integer.MAX_VALUE, firstTokenMs)))
                    .totalMs((int) Math.max(0L, Math.min(Integer.MAX_VALUE, totalMs)))
                    .promptTokens(Math.max(0, promptTokens))
                    .completionTokens(Math.max(0, completionTokens))
                    .status(StringUtils.hasText(status) ? status : "SUCCESS")
                    .errorMsg(truncate(errorMsg, 500))
                    .createTime(LocalDateTime.now())
                    .build();
            traceLogMapper.insert(entity);
        } catch (Exception ex) {
            log.warn("Failed to persist AI trace log (non-blocking): traceId={}, reason={}", traceId, ex.getMessage());
        }
    }

    public AiTraceRespDTO getByTraceId(String traceId) {
        if (!StringUtils.hasText(traceId)) {
            throw new ClientException("traceId 不能为空", BaseErrorCode.CLIENT_ERROR);
        }
        AiTraceLogDO row = traceLogMapper.selectById(traceId.trim());
        if (row == null) {
            throw new ServiceException(AiErrorCode.AI_TRACE_NOT_FOUND);
        }
        return AiTraceRespDTO.builder()
                .traceId(row.getTraceId())
                .sessionId(row.getSessionId())
                .userId(row.getUserId() != null ? String.valueOf(row.getUserId()) : null)
                .rawQuery(row.getRawQuery())
                .rewriteQuery(row.getRewriteQuery())
                .intent(row.getIntent())
                .ragHits(parseJsonSafely(row.getRagHitsJson()))
                .mcpCalls(parseJsonSafely(row.getMcpCallsJson()))
                .modelName(row.getModelName())
                .firstTokenMs(row.getFirstTokenMs())
                .totalMs(row.getTotalMs())
                .promptTokens(row.getPromptTokens())
                .completionTokens(row.getCompletionTokens())
                .status(row.getStatus())
                .errorMsg(row.getErrorMsg())
                .createTime(row.getCreateTime())
                .build();
    }

    private String toJsonSafely(List<?> items) {
        if (items == null || items.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(items);
        } catch (JsonProcessingException ex) {
            log.warn("Failed to serialize trace JSON field: {}", ex.getOriginalMessage());
            return null;
        }
    }

    private JsonNode parseJsonSafely(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) {
            return null;
        }
        return s.length() > maxLen ? s.substring(0, maxLen) : s;
    }
}
