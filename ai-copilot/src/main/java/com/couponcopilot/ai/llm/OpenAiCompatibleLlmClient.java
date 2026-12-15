package com.couponcopilot.ai.llm;

import com.couponcopilot.ai.config.AiModelProperties;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.sse.EventSource;
import okhttp3.sse.EventSourceListener;
import okhttp3.sse.EventSources;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 基于 OkHttp + SSE 的 OpenAI 兼容协议客户端（适配 DeepSeek、通义千问兼容模式及本地 Ollama/LM Studio）。
 */
@Slf4j
@Component
public class OpenAiCompatibleLlmClient implements LlmClient {

    private static final MediaType JSON_MEDIA_TYPE = MediaType.get("application/json; charset=utf-8");
    private static final String DONE_MARKER = "[DONE]";

    private final OkHttpClient okHttpClient;
    private final AiModelProperties properties;
    private final ObjectMapper objectMapper;

    public OpenAiCompatibleLlmClient(@Qualifier("llmOkHttpClient") OkHttpClient okHttpClient,
                                     AiModelProperties properties,
                                     ObjectMapper objectMapper) {
        this.okHttpClient = okHttpClient;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public String getModelName() {
        return properties.getModel();
    }

    @Override
    public Runnable streamChat(LlmStreamRequest streamRequest, LlmStreamHandler handler) {
        if (!properties.isConfigured()) {
            log.warn("LLM call aborted: model config incomplete (urlPresent={}, model={}, keyPresent={})",
                    StringUtils.hasText(properties.getBaseUrl()),
                    properties.getModel(),
                    StringUtils.hasText(properties.getApiKey()));
            handler.onError(AiErrorCode.AI_CONFIG_MISSING.code(), AiErrorCode.AI_CONFIG_MISSING.message());
            return () -> {};
        }

        String payloadJson = buildPayloadJson(streamRequest);
        Request httpRequest = new Request.Builder()
                .url(properties.resolveChatCompletionsUrl())
                .addHeader("Authorization", "Bearer " + properties.getApiKey().trim())
                .addHeader("Accept", "text/event-stream")
                .post(RequestBody.create(payloadJson, JSON_MEDIA_TYPE))
                .build();

        AtomicBoolean finished = new AtomicBoolean(false);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        // 按 index 聚合流式分片推送的 tool_calls（参数 JSON 可能被拆成多个 chunk）
        Map<Integer, ToolCallAccumulator> toolCallAccumulators = new TreeMap<>();

        EventSource eventSource = EventSources.createFactory(okHttpClient)
                .newEventSource(httpRequest, new EventSourceListener() {
                    @Override
                    public void onEvent(EventSource source, String id, String type, String data) {
                        if (cancelled.get() || !StringUtils.hasText(data)) {
                            return;
                        }
                        String trimmed = data.trim();
                        if (DONE_MARKER.equals(trimmed)) {
                            finishStream(finished, toolCallAccumulators, handler);
                            source.cancel();
                            return;
                        }

                        handleChunkJson(source, trimmed, finished, toolCallAccumulators, handler);
                    }

                    @Override
                    public void onClosed(EventSource source) {
                        // 部分 OpenAI 兼容服务在结束时直接关闭流而不发送 [DONE]，此处兜底触发完成
                        if (!cancelled.get()) {
                            finishStream(finished, toolCallAccumulators, handler);
                        }
                    }

                    @Override
                    public void onFailure(EventSource source, Throwable t, Response response) {
                        try {
                            if (cancelled.get()) {
                                return;
                            }
                            if (finished.compareAndSet(false, true)) {
                                AiErrorCode errorCode = mapFailureCode(t, response);
                                String detail = buildSafeErrorMessage(errorCode, response);
                                log.warn("LLM SSE failure: code={}, httpStatus={}, reason={}",
                                        errorCode.code(),
                                        response != null ? response.code() : -1,
                                        t != null ? t.getClass().getSimpleName() : "http_error");
                                handler.onError(errorCode.code(), detail);
                            }
                        } finally {
                            if (response != null) {
                                response.close();
                            }
                        }
                    }
                });

        return () -> {
            cancelled.set(true);
            eventSource.cancel();
        };
    }

    private void finishStream(AtomicBoolean finished,
                              Map<Integer, ToolCallAccumulator> accumulators,
                              LlmStreamHandler handler) {
        if (!finished.compareAndSet(false, true)) {
            return;
        }
        if (!accumulators.isEmpty()) {
            List<ToolCall> toolCalls = new ArrayList<>(accumulators.size());
            for (Map.Entry<Integer, ToolCallAccumulator> entry : accumulators.entrySet()) {
                ToolCall call = entry.getValue().toToolCall(entry.getKey());
                if (call != null) {
                    toolCalls.add(call);
                }
            }
            if (!toolCalls.isEmpty()) {
                handler.onToolCalls(toolCalls);
                return;
            }
        }
        handler.onComplete();
    }

    private void handleChunkJson(EventSource source,
                                 String chunkJson,
                                 AtomicBoolean finished,
                                 Map<Integer, ToolCallAccumulator> toolCallAccumulators,
                                 LlmStreamHandler handler) {
        try {
            JsonNode root = objectMapper.readTree(chunkJson);
            JsonNode errorNode = root.get("error");
            if (errorNode != null && !errorNode.isNull()) {
                String upstreamMsg = errorNode.path("message").asText("");
                log.warn("LLM stream returned error payload: {}", upstreamMsg);
                if (finished.compareAndSet(false, true)) {
                    handler.onError(AiErrorCode.AI_MODEL_CALL_ERROR.code(),
                            AiErrorCode.AI_MODEL_CALL_ERROR.message());
                }
                source.cancel();
                return;
            }

            // 优先解析尾包 usage（OpenAI / Ollama 常在 choices 为空的最后一个 chunk 中返回 usage）
            JsonNode usageNode = root.get("usage");
            if (usageNode != null && usageNode.isObject()) {
                int promptTokens = usageNode.path("prompt_tokens").asInt(0);
                int completionTokens = usageNode.path("completion_tokens").asInt(0);
                if (promptTokens > 0 || completionTokens > 0) {
                    handler.onUsage(promptTokens, completionTokens);
                }
            }

            JsonNode choices = root.get("choices");
            if (choices == null || !choices.isArray() || choices.isEmpty()) {
                return;
            }

            JsonNode firstChoice = choices.get(0);
            String finishReason = firstChoice.path("finish_reason").asText("");
            if ("length".equals(finishReason)) {
                log.warn("LLM output truncated due to finish_reason=length (context or max_tokens limit reached)");
            }

            JsonNode delta = firstChoice.path("delta");

            // 1. 聚合流式 tool_calls 分片
            JsonNode toolCallsNode = delta.get("tool_calls");
            if (toolCallsNode != null && toolCallsNode.isArray()) {
                for (JsonNode item : toolCallsNode) {
                    int index = item.path("index").asInt(0);
                    ToolCallAccumulator acc = toolCallAccumulators.computeIfAbsent(index, k -> new ToolCallAccumulator());
                    acc.merge(item);
                }
            }

            // 2. 仅读取 delta.content；首包 role-only、思考模型 reasoning_content 及尾包 usage 均安全跳过
            JsonNode contentNode = delta.path("content");
            if (contentNode.isTextual()) {
                String deltaText = contentNode.asText();
                if (!deltaText.isEmpty()) {
                    handler.onDelta(deltaText);
                }
            }
        } catch (JsonProcessingException ex) {
            log.warn("Failed to parse LLM SSE chunk JSON: {}", ex.getOriginalMessage());
        }
    }

    private String buildPayloadJson(LlmStreamRequest streamRequest) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.getModel());
        body.put("stream", true);
        body.put("stream_options", Map.of("include_usage", true));
        body.put("messages", streamRequest.getMessages());
        if (streamRequest.getTools() != null && !streamRequest.getTools().isEmpty()) {
            body.put("tools", streamRequest.getTools());
            body.put("tool_choice", "auto");
        }

        Double temperature = streamRequest.getTemperature() != null
                ? streamRequest.getTemperature()
                : properties.getTemperature();
        if (temperature != null) {
            body.put("temperature", temperature);
        }

        Integer maxTokens = streamRequest.getMaxTokens() != null
                ? streamRequest.getMaxTokens()
                : properties.getMaxTokens();
        if (maxTokens != null && maxTokens > 0) {
            body.put("max_tokens", maxTokens);
        }

        if (StringUtils.hasText(properties.getReasoningEffort())) {
            body.put("reasoning_effort", properties.getReasoningEffort().trim());
        }

        try {
            return objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("序列化大模型请求参数失败", ex);
        }
    }

    private static AiErrorCode mapFailureCode(Throwable t, Response response) {
        if (response != null) {
            int code = response.code();
            if (code == 401 || code == 403) {
                return AiErrorCode.AI_AUTH_FAILED;
            }
            if (code == 429) {
                return AiErrorCode.AI_RATE_LIMITED;
            }
            return AiErrorCode.AI_MODEL_CALL_ERROR;
        }
        if (t instanceof SocketTimeoutException || t instanceof InterruptedIOException) {
            return AiErrorCode.AI_MODEL_TIMEOUT;
        }
        return AiErrorCode.AI_MODEL_CALL_ERROR;
    }

    private static String buildSafeErrorMessage(AiErrorCode errorCode, Response response) {
        if (response != null && response.code() >= 500) {
            return errorCode.message() + "（上游 HTTP " + response.code() + "）";
        }
        return errorCode.message();
    }

    /**
     * 负责把多个 SSE chunk 中的 tool_call 字段拼接成完整对象。
     */
    private static class ToolCallAccumulator {
        private String id;
        private String type = "function";
        private String name;
        private final StringBuilder arguments = new StringBuilder();

        void merge(JsonNode node) {
            if (node.hasNonNull("id") && StringUtils.hasText(node.get("id").asText())) {
                this.id = node.get("id").asText();
            }
            if (node.hasNonNull("type") && StringUtils.hasText(node.get("type").asText())) {
                this.type = node.get("type").asText();
            }
            JsonNode fn = node.get("function");
            if (fn != null && fn.isObject()) {
                if (fn.hasNonNull("name") && StringUtils.hasText(fn.get("name").asText())) {
                    this.name = this.name == null ? fn.get("name").asText() : this.name + fn.get("name").asText();
                }
                if (fn.hasNonNull("arguments")) {
                    this.arguments.append(fn.get("arguments").asText());
                }
            }
        }

        ToolCall toToolCall(int index) {
            if (!StringUtils.hasText(name)) {
                return null;
            }
            String resolvedId = StringUtils.hasText(id) ? id : "call_" + index;
            String resolvedArgs = arguments.length() > 0 ? arguments.toString() : "{}";
            return ToolCall.builder()
                    .id(resolvedId)
                    .type(type)
                    .function(ToolCall.FunctionCall.builder()
                            .name(name)
                            .arguments(resolvedArgs)
                            .build())
                    .build();
        }
    }
}
