package com.couponcopilot.ai.llm;

import com.couponcopilot.ai.config.AiModelProperties;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.sse.EventSource;
import okhttp3.sse.EventSourceListener;
import okhttp3.sse.EventSources;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 基于 OkHttp + SSE 的 OpenAI 兼容协议客户端（适配 DeepSeek、通义千问兼容模式及本地 Ollama/LM Studio）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OpenAiCompatibleLlmClient implements LlmClient {

    private static final MediaType JSON_MEDIA_TYPE = MediaType.get("application/json; charset=utf-8");
    private static final String DONE_MARKER = "[DONE]";

    private final OkHttpClient okHttpClient;
    private final AiModelProperties properties;
    private final ObjectMapper objectMapper;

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

        EventSource eventSource = EventSources.createFactory(okHttpClient)
                .newEventSource(httpRequest, new EventSourceListener() {
                    @Override
                    public void onEvent(EventSource source, String id, String type, String data) {
                        if (cancelled.get() || !StringUtils.hasText(data)) {
                            return;
                        }
                        String trimmed = data.trim();
                        if (DONE_MARKER.equals(trimmed)) {
                            if (finished.compareAndSet(false, true)) {
                                handler.onComplete();
                            }
                            source.cancel();
                            return;
                        }

                        handleChunkJson(source, trimmed, finished, handler);
                    }

                    @Override
                    public void onClosed(EventSource source) {
                        // 部分 OpenAI 兼容服务在结束时直接关闭流而不发送 [DONE]，此处兜底触发完成
                        if (!cancelled.get() && finished.compareAndSet(false, true)) {
                            handler.onComplete();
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

    private void handleChunkJson(EventSource source,
                                 String chunkJson,
                                 AtomicBoolean finished,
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

            JsonNode choices = root.get("choices");
            if (choices == null || !choices.isArray() || choices.isEmpty()) {
                return;
            }

            // 仅读取 delta.content；首包 role-only、思考模型 reasoning_content 及尾包 usage 均安全跳过
            JsonNode contentNode = choices.get(0).path("delta").path("content");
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
        body.put("messages", streamRequest.getMessages());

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
}
