package com.couponcopilot.ai.service;

import com.couponcopilot.ai.config.AiModelProperties;
import com.couponcopilot.ai.dto.req.ChatStreamReqDTO;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.ai.llm.ChatMessage;
import com.couponcopilot.ai.llm.LlmClient;
import com.couponcopilot.ai.llm.LlmStreamHandler;
import com.couponcopilot.ai.llm.LlmStreamRequest;
import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.result.Result;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * AI 流式对话编排服务：负责构建上下文、调度异步 SSE 推流与清理线程上下文。
 */
@Slf4j
@Service
public class AiChatService {

    private final LlmClient llmClient;
    private final AiModelProperties properties;
    private final ThreadPoolExecutor aiSseExecutor;
    private final ObjectMapper objectMapper;

    public AiChatService(LlmClient llmClient,
                         AiModelProperties properties,
                         @Qualifier("aiSseExecutor") ThreadPoolExecutor aiSseExecutor,
                         ObjectMapper objectMapper) {
        this.llmClient = llmClient;
        this.properties = properties;
        this.aiSseExecutor = aiSseExecutor;
        this.objectMapper = objectMapper;
    }

    /**
     * 发起单轮 SSE 流式对话，按标准事件名推送 thinking -> delta -> done / error。
     */
    public SseEmitter streamChat(ChatStreamReqDTO req) {
        // 在初始请求线程同步捕获 traceId 与用户身份，避免异步线程中丢失
        String traceId = MDC.get(Result.TRACE_ID_MDC_KEY);
        UserInfo userInfo = UserContext.get();
        String sessionId = StringUtils.hasText(req.getSessionId())
                ? req.getSessionId().trim()
                : UUID.randomUUID().toString().replace("-", "").substring(0, 16);

        SseEmitter emitter = new SseEmitter(properties.getSseTimeoutMs());
        AtomicBoolean emitterClosed = new AtomicBoolean(false);
        AtomicReference<Runnable> upstreamCancelRef = new AtomicReference<>(() -> {});
        long startNanos = System.nanoTime();
        AtomicLong firstTokenMsRef = new AtomicLong(-1L);

        registerLifecycleCallbacks(emitter, emitterClosed, upstreamCancelRef, traceId);

        List<ChatMessage> messages = List.of(
                ChatMessage.system(buildSystemPrompt(userInfo)),
                ChatMessage.user(req.getMessage().trim())
        );

        try {
            aiSseExecutor.execute(() -> runInContext(traceId, userInfo, () -> {
                if (emitterClosed.get()) {
                    return;
                }
                sendEvent(emitter, emitterClosed, upstreamCancelRef, "thinking",
                        Map.of("stage", "chat", "message", "正在思考..."));

                if (emitterClosed.get()) {
                    return;
                }

                LlmStreamRequest llmReq = LlmStreamRequest.builder()
                        .messages(messages)
                        .temperature(properties.getTemperature())
                        .maxTokens(properties.getMaxTokens())
                        .build();

                Runnable cancelHandle = llmClient.streamChat(llmReq, new LlmStreamHandler() {
                    @Override
                    public void onDelta(String content) {
                        runWithTraceId(traceId, () -> {
                            firstTokenMsRef.compareAndSet(-1L, elapsedMs(startNanos));
                            sendEvent(emitter, emitterClosed, upstreamCancelRef, "delta",
                                    Map.of("content", content));
                        });
                    }

                    @Override
                    public void onComplete() {
                        runWithTraceId(traceId, () -> {
                            if (emitterClosed.get()) {
                                return;
                            }
                            Map<String, Object> donePayload = new LinkedHashMap<>();
                            donePayload.put("sessionId", sessionId);
                            donePayload.put("traceId", traceId);
                            donePayload.put("model", llmClient.getModelName());
                            long firstTokenMs = firstTokenMsRef.get();
                            donePayload.put("firstTokenMs", firstTokenMs >= 0 ? firstTokenMs : elapsedMs(startNanos));
                            donePayload.put("totalMs", elapsedMs(startNanos));
                            sendEvent(emitter, emitterClosed, upstreamCancelRef, "done", donePayload);
                            completeEmitter(emitter, emitterClosed);
                        });
                    }

                    @Override
                    public void onError(String errorCode, String errorMessage) {
                        runWithTraceId(traceId, () -> emitErrorAndComplete(
                                emitter, emitterClosed, upstreamCancelRef, errorCode, errorMessage, traceId));
                    }
                });

                upstreamCancelRef.set(cancelHandle);
                if (emitterClosed.get()) {
                    cancelHandle.run();
                }
            }));
        } catch (RejectedExecutionException ex) {
            log.warn("AI SSE thread pool saturated, traceId={}", traceId);
            emitErrorAndComplete(emitter, emitterClosed, upstreamCancelRef,
                    AiErrorCode.AI_BUSY.code(), AiErrorCode.AI_BUSY.message(), traceId);
        }

        return emitter;
    }

    private void registerLifecycleCallbacks(SseEmitter emitter,
                                            AtomicBoolean emitterClosed,
                                            AtomicReference<Runnable> upstreamCancelRef,
                                            String traceId) {
        Runnable cleanup = () -> {
            emitterClosed.set(true);
            Runnable cancel = upstreamCancelRef.getAndSet(() -> {});
            cancel.run();
        };
        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> {
            runWithTraceId(traceId, () -> log.warn("AI SSE emitter timed out, cancelling upstream stream"));
            cleanup.run();
            emitter.complete();
        });
        emitter.onError(ex -> {
            runWithTraceId(traceId, () -> log.debug("AI SSE emitter closed with error: {}", ex.getMessage()));
            cleanup.run();
        });
    }

    private void emitErrorAndComplete(SseEmitter emitter,
                                      AtomicBoolean emitterClosed,
                                      AtomicReference<Runnable> upstreamCancelRef,
                                      String errorCode,
                                      String errorMessage,
                                      String traceId) {
        if (emitterClosed.get()) {
            return;
        }
        Map<String, Object> errorPayload = new LinkedHashMap<>();
        errorPayload.put("code", errorCode);
        errorPayload.put("message", errorMessage);
        errorPayload.put("traceId", traceId);
        sendEvent(emitter, emitterClosed, upstreamCancelRef, "error", errorPayload);
        completeEmitter(emitter, emitterClosed);
    }

    private void sendEvent(SseEmitter emitter,
                           AtomicBoolean emitterClosed,
                           AtomicReference<Runnable> upstreamCancelRef,
                           String eventName,
                           Object payload) {
        if (emitterClosed.get()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(payload);
            emitter.send(SseEmitter.event().name(eventName).data(json));
        } catch (JsonProcessingException ex) {
            log.error("Failed to serialize SSE payload for event={}", eventName, ex);
        } catch (IOException | IllegalStateException ex) {
            // 客户端主动断开或连接已关闭时立即取消上游模型请求，防止空跑浪费 Token
            log.debug("SSE client disconnected while sending event={}, reason={}", eventName, ex.getMessage());
            emitterClosed.set(true);
            Runnable cancel = upstreamCancelRef.getAndSet(() -> {});
            cancel.run();
        }
    }

    private static void completeEmitter(SseEmitter emitter, AtomicBoolean emitterClosed) {
        if (emitterClosed.compareAndSet(false, true)) {
            try {
                emitter.complete();
            } catch (IllegalStateException ignored) {
                // 连接已由容器回收时忽略
            }
        }
    }

    private static String buildSystemPrompt(UserInfo userInfo) {
        UserRole role = userInfo != null ? userInfo.getRole() : null;
        if (role == UserRole.MERCHANT) {
            return "你是 coupon-copilot 卡券智能副驾驶的商家运营助手。请用简洁清晰的中文回答商家关于优惠券运营、活动设计与常见问题；"
                    + "当前尚未接入实时业务工具与知识库，切勿编造真实店铺库存或系统状态数据。";
        }
        if (role == UserRole.CUSTOMER) {
            return "你是 coupon-copilot 卡券智能副驾驶的买家导购助手。请用简洁友好的中文解答优惠券使用疑问；"
                    + "当前尚未接入实时卡包查询与试算工具，切勿编造用户卡包或优惠金额数据。";
        }
        return "你是 coupon-copilot 卡券智能副驾驶，请用简洁准确的中文回答用户问题；"
                + "当前尚未接入实时业务查询工具，切勿编造真实数据库或库存数据。";
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    private static void runInContext(String traceId, UserInfo userInfo, Runnable action) {
        if (StringUtils.hasText(traceId)) {
            MDC.put(Result.TRACE_ID_MDC_KEY, traceId);
        }
        if (userInfo != null) {
            UserContext.set(userInfo);
        }
        try {
            action.run();
        } finally {
            UserContext.clear();
            MDC.remove(Result.TRACE_ID_MDC_KEY);
        }
    }

    private static void runWithTraceId(String traceId, Runnable action) {
        if (StringUtils.hasText(traceId)) {
            MDC.put(Result.TRACE_ID_MDC_KEY, traceId);
        }
        try {
            action.run();
        } finally {
            MDC.remove(Result.TRACE_ID_MDC_KEY);
        }
    }
}
