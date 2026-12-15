package com.couponcopilot.ai.service;

import com.couponcopilot.ai.config.AiAgentProperties;
import com.couponcopilot.ai.config.AiModelProperties;
import com.couponcopilot.ai.dao.entity.AiActionConfirmDO;
import com.couponcopilot.ai.dto.req.ChatStreamReqDTO;
import com.couponcopilot.ai.dto.resp.CitationDTO;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.ai.llm.ChatMessage;
import com.couponcopilot.ai.llm.LlmClient;
import com.couponcopilot.ai.llm.LlmStreamHandler;
import com.couponcopilot.ai.llm.LlmStreamRequest;
import com.couponcopilot.ai.llm.ToolCall;
import com.couponcopilot.ai.rag.RagRetrievalService;
import com.couponcopilot.ai.rag.intent.ChatIntent;
import com.couponcopilot.ai.rag.intent.IntentRouter;
import com.couponcopilot.ai.rag.rewrite.QueryRewriter;
import com.couponcopilot.ai.tool.AgentTool;
import com.couponcopilot.ai.tool.ToolExecutionContext;
import com.couponcopilot.ai.tool.ToolRegistry;
import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.result.Result;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * AI 流式对话编排服务：支持多轮 Function Calling 循环（上限 5 轮、单工具超时 5s）与标准 SSE 推流。
 */
@Slf4j
@Service
public class AiChatService {

    private final LlmClient llmClient;
    private final AiModelProperties modelProperties;
    private final AiAgentProperties agentProperties;
    private final ToolRegistry toolRegistry;
    private final AiActionConfirmService actionConfirmService;
    private final ChatMemoryService chatMemoryService;
    private final IntentRouter intentRouter;
    private final QueryRewriter queryRewriter;
    private final RagRetrievalService ragRetrievalService;
    private final AiTraceLogService aiTraceLogService;
    private final ThreadPoolExecutor aiSseExecutor;
    private final ObjectMapper objectMapper;

    public AiChatService(LlmClient llmClient,
                         AiModelProperties modelProperties,
                         AiAgentProperties agentProperties,
                         ToolRegistry toolRegistry,
                         AiActionConfirmService actionConfirmService,
                         ChatMemoryService chatMemoryService,
                         IntentRouter intentRouter,
                         QueryRewriter queryRewriter,
                         RagRetrievalService ragRetrievalService,
                         AiTraceLogService aiTraceLogService,
                         @Qualifier("aiSseExecutor") ThreadPoolExecutor aiSseExecutor,
                         ObjectMapper objectMapper) {
        this.llmClient = llmClient;
        this.modelProperties = modelProperties;
        this.agentProperties = agentProperties;
        this.toolRegistry = toolRegistry;
        this.actionConfirmService = actionConfirmService;
        this.chatMemoryService = chatMemoryService;
        this.intentRouter = intentRouter;
        this.queryRewriter = queryRewriter;
        this.ragRetrievalService = ragRetrievalService;
        this.aiTraceLogService = aiTraceLogService;
        this.aiSseExecutor = aiSseExecutor;
        this.objectMapper = objectMapper;
    }

    /**
     * 发起 SSE 流式对话，按标准事件名推送 thinking -> (tool_call)* -> delta -> done / error。
     */
    public SseEmitter streamChat(ChatStreamReqDTO req) {
        // 在初始请求线程同步捕获 traceId 与用户身份，避免异步线程中丢失
        String mdcTraceId = MDC.get(Result.TRACE_ID_MDC_KEY);
        String traceId = StringUtils.hasText(mdcTraceId)
                ? mdcTraceId.trim()
                : UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        UserInfo userInfo = UserContext.get();
        String sessionId = StringUtils.hasText(req.getSessionId())
                ? req.getSessionId().trim()
                : UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String userMessage = req.getMessage().trim();

        // 入口同步校验/创建会话（跨用户或跨角色复用 sessionId 直接抛出 A000406）
        boolean persistMemory = chatMemoryService.ensureSession(sessionId, userInfo, userMessage);

        SseEmitter emitter = new SseEmitter(modelProperties.getSseTimeoutMs());
        AtomicBoolean emitterClosed = new AtomicBoolean(false);
        AtomicReference<Runnable> upstreamCancelRef = new AtomicReference<>(() -> {});
        AtomicReference<CountDownLatch> activeLatchRef = new AtomicReference<>();
        long startNanos = System.nanoTime();
        AtomicLong firstTokenMsRef = new AtomicLong(-1L);

        registerLifecycleCallbacks(emitter, emitterClosed, upstreamCancelRef, activeLatchRef, traceId);

        ToolExecutionContext toolContext = ToolExecutionContext.builder()
                .userInfo(userInfo)
                .traceId(traceId)
                .build();

        try {
            aiSseExecutor.execute(() -> runInContext(traceId, userInfo, () ->
                    runAgentLoop(userMessage, persistMemory, toolContext, sessionId, traceId, startNanos,
                            firstTokenMsRef, emitter, emitterClosed, upstreamCancelRef, activeLatchRef)));
        } catch (RejectedExecutionException ex) {
            log.warn("AI SSE thread pool saturated, traceId={}", traceId);
            emitErrorAndComplete(emitter, emitterClosed, upstreamCancelRef,
                    AiErrorCode.AI_BUSY.code(), AiErrorCode.AI_BUSY.message(), traceId);
        }

        return emitter;
    }

    private void runAgentLoop(String userMessage,
                              boolean persistMemory,
                              ToolExecutionContext toolContext,
                              String sessionId,
                              String traceId,
                              long startNanos,
                              AtomicLong firstTokenMsRef,
                              SseEmitter emitter,
                              AtomicBoolean emitterClosed,
                              AtomicReference<Runnable> upstreamCancelRef,
                              AtomicReference<CountDownLatch> activeLatchRef) {
        if (emitterClosed.get()) {
            return;
        }

        // 先加载最近 N 轮历史消息，再落库本轮 user 消息，防止本轮提问重复出现两次
        List<ChatMessage> recentHistory = persistMemory
                ? chatMemoryService.loadRecentMessages(sessionId)
                : List.of();
        if (persistMemory) {
            chatMemoryService.saveUserMessage(sessionId, userMessage);
        }

        // 意图粗分流：CHAT（闲聊）/ QA（规则问答走向量检索）/ ACTION（业务操作走工具调用）
        ChatIntent intent = intentRouter.route(userMessage, recentHistory);
        sendEvent(emitter, emitterClosed, upstreamCancelRef, "thinking",
                Map.of("stage", "intent", "intent", intent.name(), "message", resolveIntentMessage(intent)));

        String rewriteQuery = userMessage;
        RagRetrievalService.RagRetrievalResult retrieval = RagRetrievalService.RagRetrievalResult.empty();
        if (intent == ChatIntent.QA) {
            rewriteQuery = queryRewriter.rewrite(userMessage, recentHistory);
            if (!rewriteQuery.equals(userMessage)) {
                sendEvent(emitter, emitterClosed, upstreamCancelRef, "thinking",
                        Map.of("stage", "rewrite",
                                "rewriteQuery", rewriteQuery,
                                "message", "已结合上下文改写问题：" + rewriteQuery));
            }
            sendEvent(emitter, emitterClosed, upstreamCancelRef, "thinking",
                    Map.of("stage", "retrieve", "message", "正在检索知识库规则..."));
            retrieval = ragRetrievalService.retrieve(rewriteQuery);
            if (retrieval.hasCitations()) {
                sendEvent(emitter, emitterClosed, upstreamCancelRef, "citation", retrieval.citations());
            }
        }

        List<ChatMessage> conversation = new ArrayList<>();
        conversation.add(ChatMessage.system(buildSystemPrompt(toolContext.getUserInfo(), intent, retrieval)));
        conversation.addAll(recentHistory);
        conversation.add(ChatMessage.user(userMessage));

        int maxIterations = Math.max(1, agentProperties.getMaxIterations());
        UserRole currentRole = toolContext.getUserInfo() != null ? toolContext.getUserInfo().getRole() : null;
        // 仅 ACTION 意图携带按 X-Role 硬裁剪后的工具列表；QA 与 CHAT 零工具，避免误调并节省上下文
        List<Map<String, Object>> toolDefs = intent == ChatIntent.ACTION
                ? toolRegistry.listOpenAiToolDefinitions(currentRole)
                : List.of();
        List<Map<String, Object>> toolCallLogs = new ArrayList<>();
        List<CitationDTO> citations = retrieval.citations();
        AtomicInteger promptTokensRef = new AtomicInteger(0);
        AtomicInteger completionTokensRef = new AtomicInteger(0);
        Long userId = toolContext.getUserInfo() != null ? toolContext.getUserInfo().getUserId() : null;

        for (int iteration = 1; iteration <= maxIterations; iteration++) {
            if (emitterClosed.get()) {
                return;
            }

            RoundOutcome outcome = executeOneLlmRound(
                    conversation, toolDefs, traceId, startNanos, firstTokenMsRef,
                    promptTokensRef, completionTokensRef,
                    emitter, emitterClosed, upstreamCancelRef, activeLatchRef);

            if (emitterClosed.get()) {
                return;
            }
            if (outcome.errorCode != null) {
                long totalMs = elapsedMs(startNanos);
                long firstTokenMs = firstTokenMsRef.get() >= 0 ? firstTokenMsRef.get() : totalMs;
                aiTraceLogService.recordTrace(
                        traceId, sessionId, userId, userMessage, rewriteQuery, intent.name(),
                        citations, toolCallLogs, llmClient.getModelName(),
                        firstTokenMs, totalMs, promptTokensRef.get(), completionTokensRef.get(),
                        "ERROR", outcome.errorCode + ": " + outcome.errorMessage);
                emitErrorAndComplete(emitter, emitterClosed, upstreamCancelRef,
                        outcome.errorCode, outcome.errorMessage, traceId);
                return;
            }
            if (outcome.toolCalls == null || outcome.toolCalls.isEmpty()) {
                // 兜底：部分推理模型在调完工具后可能仅输出思考 token 而未吐正文，避免前端出现空白气泡
                String finalText = outcome.assistantText;
                if (!StringUtils.hasText(finalText) && !toolCallLogs.isEmpty()) {
                    finalText = "已完成工具查询，但模型未返回文字总结，请重试或换一种问法。";
                    firstTokenMsRef.compareAndSet(-1L, elapsedMs(startNanos));
                    sendEvent(emitter, emitterClosed, upstreamCancelRef, "delta", Map.of("content", finalText));
                }
                // 本轮未请求工具，说明模型已输出最终回答，先持久化 assistant 回复（含 citations）再落 Trace 并推送 trace + done
                if (persistMemory && StringUtils.hasText(finalText)) {
                    chatMemoryService.saveAssistantMessage(sessionId, finalText, toolCallLogs, citations);
                }
                long totalMs = elapsedMs(startNanos);
                long firstTokenMs = firstTokenMsRef.get() >= 0 ? firstTokenMsRef.get() : totalMs;
                int promptTokens = promptTokensRef.get();
                int completionTokens = completionTokensRef.get();
                aiTraceLogService.recordTrace(
                        traceId, sessionId, userId, userMessage, rewriteQuery, intent.name(),
                        citations, toolCallLogs, llmClient.getModelName(),
                        firstTokenMs, totalMs, promptTokens, completionTokens,
                        "SUCCESS", null);

                Map<String, Object> tracePayload = new LinkedHashMap<>();
                tracePayload.put("traceId", traceId);
                tracePayload.put("intent", intent.name());
                tracePayload.put("rewriteQuery", rewriteQuery);
                tracePayload.put("firstTokenMs", firstTokenMs);
                tracePayload.put("totalMs", totalMs);
                tracePayload.put("promptTokens", promptTokens);
                tracePayload.put("completionTokens", completionTokens);
                tracePayload.put("citationCount", citations != null ? citations.size() : 0);
                tracePayload.put("toolCallCount", toolCallLogs.size());
                sendEvent(emitter, emitterClosed, upstreamCancelRef, "trace", tracePayload);

                Map<String, Object> donePayload = new LinkedHashMap<>();
                donePayload.put("sessionId", sessionId);
                donePayload.put("traceId", traceId);
                donePayload.put("model", llmClient.getModelName());
                donePayload.put("intent", intent.name());
                donePayload.put("rewriteQuery", rewriteQuery);
                donePayload.put("citationCount", citations != null ? citations.size() : 0);
                donePayload.put("firstTokenMs", firstTokenMs);
                donePayload.put("totalMs", totalMs);
                donePayload.put("promptTokens", promptTokens);
                donePayload.put("completionTokens", completionTokens);
                donePayload.put("iterations", iteration);
                sendEvent(emitter, emitterClosed, upstreamCancelRef, "done", donePayload);
                completeEmitter(emitter, emitterClosed);
                return;
            }

            // 达到最大迭代次数仍要求调工具时强行中止，防止死循环烧 Token
            if (iteration >= maxIterations) {
                log.warn("Agent reached max iterations ({}), aborting loop", maxIterations);
                long totalMs = elapsedMs(startNanos);
                long firstTokenMs = firstTokenMsRef.get() >= 0 ? firstTokenMsRef.get() : totalMs;
                aiTraceLogService.recordTrace(
                        traceId, sessionId, userId, userMessage, rewriteQuery, intent.name(),
                        citations, toolCallLogs, llmClient.getModelName(),
                        firstTokenMs, totalMs, promptTokensRef.get(), completionTokensRef.get(),
                        "ERROR", AiErrorCode.AI_MAX_ITERATIONS_EXCEEDED.code() + ": "
                                + AiErrorCode.AI_MAX_ITERATIONS_EXCEEDED.message());
                emitErrorAndComplete(emitter, emitterClosed, upstreamCancelRef,
                        AiErrorCode.AI_MAX_ITERATIONS_EXCEEDED.code(),
                        AiErrorCode.AI_MAX_ITERATIONS_EXCEEDED.message(),
                        traceId);
                return;
            }

            // 记录本轮 assistant 的 tool_calls，随后逐个执行工具并把结果回填为 tool 消息
            String assistantContent = outcome.assistantText.isEmpty() ? null : outcome.assistantText;
            conversation.add(ChatMessage.assistantToolCalls(assistantContent, outcome.toolCalls));

            for (ToolCall toolCall : outcome.toolCalls) {
                if (emitterClosed.get()) {
                    return;
                }
                String toolName = toolCall.getFunction() != null ? toolCall.getFunction().getName() : "";
                String rawArgs = toolCall.getFunction() != null ? toolCall.getFunction().getArguments() : "{}";

                Map<String, Object> runningEvent = new LinkedHashMap<>();
                runningEvent.put("status", "running");
                runningEvent.put("toolName", toolName);
                runningEvent.put("arguments", rawArgs);
                sendEvent(emitter, emitterClosed, upstreamCancelRef, "tool_call", runningEvent);

                long toolStart = System.nanoTime();
                ToolExecOutcome execOutcome = executeSingleTool(sessionId, toolName, rawArgs, toolContext);
                long toolDurationMs = elapsedMs(toolStart);

                if (execOutcome.pendingAction != null) {
                    AiActionConfirmDO pending = execOutcome.pendingAction;
                    Map<String, Object> confirmCard = new LinkedHashMap<>();
                    confirmCard.put("actionId", String.valueOf(pending.getId()));
                    confirmCard.put("toolName", pending.getToolName());
                    confirmCard.put("arguments", parseJsonSafely(pending.getArgumentsJson()));
                    confirmCard.put("summaryText", pending.getSummaryText());
                    confirmCard.put("status", pending.getStatus());
                    confirmCard.put("expireTime", pending.getExpireTime());
                    sendEvent(emitter, emitterClosed, upstreamCancelRef, "confirm_required", confirmCard);
                }

                Map<String, Object> completedEvent = new LinkedHashMap<>();
                String toolEventStatus = execOutcome.rejected ? "rejected"
                        : (execOutcome.pendingAction != null ? "pending_confirm" : "completed");
                completedEvent.put("status", toolEventStatus);
                completedEvent.put("toolName", toolName);
                completedEvent.put("durationMs", toolDurationMs);
                sendEvent(emitter, emitterClosed, upstreamCancelRef, "tool_call", completedEvent);

                Map<String, Object> logItem = new LinkedHashMap<>();
                logItem.put("toolName", toolName);
                logItem.put("arguments", parseJsonSafely(rawArgs));
                logItem.put("status", toolEventStatus);
                logItem.put("durationMs", toolDurationMs);
                if (execOutcome.pendingAction != null) {
                    logItem.put("actionId", String.valueOf(execOutcome.pendingAction.getId()));
                }
                toolCallLogs.add(logItem);

                conversation.add(ChatMessage.toolResult(toolCall.getId(), toolName, execOutcome.resultJson));
            }
        }
    }

    private RoundOutcome executeOneLlmRound(List<ChatMessage> conversation,
                                            List<Map<String, Object>> toolDefs,
                                            String traceId,
                                            long startNanos,
                                            AtomicLong firstTokenMsRef,
                                            AtomicInteger promptTokensRef,
                                            AtomicInteger completionTokensRef,
                                            SseEmitter emitter,
                                            AtomicBoolean emitterClosed,
                                            AtomicReference<Runnable> upstreamCancelRef,
                                            AtomicReference<CountDownLatch> activeLatchRef) {
        CountDownLatch latch = new CountDownLatch(1);
        activeLatchRef.set(latch);

        StringBuilder assistantText = new StringBuilder();
        AtomicReference<List<ToolCall>> toolCallsRef = new AtomicReference<>();
        AtomicReference<String> errorCodeRef = new AtomicReference<>();
        AtomicReference<String> errorMsgRef = new AtomicReference<>();

        LlmStreamRequest llmReq = LlmStreamRequest.builder()
                .messages(List.copyOf(conversation))
                .temperature(modelProperties.getTemperature())
                .maxTokens(modelProperties.getMaxTokens())
                .tools(toolDefs)
                .build();

        Runnable cancelHandle = llmClient.streamChat(llmReq, new LlmStreamHandler() {
            @Override
            public void onDelta(String content) {
                runWithTraceId(traceId, () -> {
                    assistantText.append(content);
                    firstTokenMsRef.compareAndSet(-1L, elapsedMs(startNanos));
                    sendEvent(emitter, emitterClosed, upstreamCancelRef, "delta",
                            Map.of("content", content));
                });
            }

            @Override
            public void onToolCalls(List<ToolCall> toolCalls) {
                toolCallsRef.set(toolCalls);
                latch.countDown();
            }

            @Override
            public void onUsage(int promptTokens, int completionTokens) {
                promptTokensRef.addAndGet(Math.max(0, promptTokens));
                completionTokensRef.addAndGet(Math.max(0, completionTokens));
            }

            @Override
            public void onComplete() {
                latch.countDown();
            }

            @Override
            public void onError(String errorCode, String errorMessage) {
                errorCodeRef.set(errorCode);
                errorMsgRef.set(errorMessage);
                latch.countDown();
            }
        });

        upstreamCancelRef.set(cancelHandle);
        if (emitterClosed.get()) {
            cancelHandle.run();
            latch.countDown();
        }

        try {
            latch.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            cancelHandle.run();
            return RoundOutcome.error(AiErrorCode.AI_MODEL_CALL_ERROR.code(), "对话执行被中断");
        } finally {
            activeLatchRef.compareAndSet(latch, null);
            upstreamCancelRef.compareAndSet(cancelHandle, () -> {});
        }

        if (errorCodeRef.get() != null) {
            return RoundOutcome.error(errorCodeRef.get(), errorMsgRef.get());
        }
        return new RoundOutcome(assistantText.toString(), toolCallsRef.get(), null, null);
    }

    private ToolExecOutcome executeSingleTool(String sessionId,
                                              String toolName,
                                              String rawArgs,
                                              ToolExecutionContext context) {
        Optional<AgentTool> toolOpt = toolRegistry.findByName(toolName);
        if (toolOpt.isEmpty()) {
            log.warn("LLM requested unknown tool: {}", toolName);
            return ToolExecOutcome.completed(
                    "{\"code\":\"A000404\",\"message\":\"未找到名为 " + escapeJson(toolName) + " 的工具\"}");
        }

        // 纵深防御：即使模型通过 Prompt 注入或幻觉强行调用隐藏工具，执行期二次鉴权仍严格拦截
        UserRole currentRole = context != null && context.getUserInfo() != null
                ? context.getUserInfo().getRole()
                : null;
        AgentTool tool = toolOpt.get();
        if (!toolRegistry.isAllowed(tool, currentRole)) {
            log.warn("Security guard blocked unauthorized tool call: role={}, tool={}", currentRole, toolName);
            return ToolExecOutcome.rejected("{\"code\":\"" + AiErrorCode.AI_TOOL_FORBIDDEN.code()
                    + "\",\"message\":\"当前角色无权调用工具 " + escapeJson(toolName) + "\"}");
        }

        JsonNode argsNode;
        try {
            String json = StringUtils.hasText(rawArgs) ? rawArgs : "{}";
            argsNode = objectMapper.readTree(json);
        } catch (JsonProcessingException ex) {
            log.warn("Invalid JSON arguments for tool={}: {}", toolName, ex.getOriginalMessage());
            return ToolExecOutcome.completed(
                    "{\"code\":\"A000100\",\"message\":\"工具参数不是合法 JSON，请修正参数格式后重试\"}");
        }

        // 高危写操作强制 HITL 拦截：绝不直接写库，先校验参数再落库 PENDING 并推送确认卡片
        if (tool.requiresConfirmation()) {
            String validationErr = tool.validateArguments(argsNode, context);
            if (validationErr != null) {
                return ToolExecOutcome.completed(
                        "{\"code\":\"A000001\",\"message\":\"" + escapeJson(validationErr) + "\"}");
            }
            try {
                AiActionConfirmDO pending = actionConfirmService.createPendingAction(sessionId, tool, argsNode, context);
                String feedback = "{\"status\":\"PENDING_CONFIRMATION\",\"actionId\":\"" + pending.getId()
                        + "\",\"summaryText\":\"" + escapeJson(pending.getSummaryText())
                        + "\",\"message\":\"已生成人工确认卡片，等待用户在界面点击确认，请简洁提示用户核对卡片信息并确认。\"}";
                return ToolExecOutcome.pending(feedback, pending);
            } catch (Exception ex) {
                log.error("Failed to create HITL pending record for tool={}", toolName, ex);
                return ToolExecOutcome.completed("{\"code\":\"B000001\",\"message\":\"创建人工确认单失败，请稍后重试\"}");
            }
        }

        try {
            return ToolExecOutcome.completed(tool.execute(argsNode, context));
        } catch (Exception ex) {
            log.error("Unexpected error executing tool={}", toolName, ex);
            return ToolExecOutcome.completed("{\"code\":\"B000001\",\"message\":\"工具执行内部异常\"}");
        }
    }

    private Object parseJsonSafely(String json) {
        if (!StringUtils.hasText(json)) {
            return Map.of();
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception ex) {
            return json;
        }
    }

    private void registerLifecycleCallbacks(SseEmitter emitter,
                                            AtomicBoolean emitterClosed,
                                            AtomicReference<Runnable> upstreamCancelRef,
                                            AtomicReference<CountDownLatch> activeLatchRef,
                                            String traceId) {
        Runnable cleanup = () -> {
            emitterClosed.set(true);
            Runnable cancel = upstreamCancelRef.getAndSet(() -> {});
            cancel.run();
            CountDownLatch latch = activeLatchRef.getAndSet(null);
            if (latch != null) {
                latch.countDown();
            }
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

    private static String resolveIntentMessage(ChatIntent intent) {
        return switch (intent) {
            case QA -> "识别为规则/排障问答，准备检索知识库...";
            case ACTION -> "识别为业务操作请求，准备调用业务工具...";
            case CHAT -> "正在思考...";
        };
    }

    private static String buildSystemPrompt(UserInfo userInfo,
                                            ChatIntent intent,
                                            RagRetrievalService.RagRetrievalResult retrieval) {
        if (intent == ChatIntent.QA) {
            if (retrieval != null && retrieval.hasCitations()) {
                return "你是 coupon-copilot 卡券智能副驾驶的规则与排障专家。请严格依据下方【参考知识库】用简洁清晰的中文回答用户问题：\n"
                        + "1. 必须忠实于参考知识库中的错误码、数值、状态码与规则，在引用具体结论的句末标注对应编号角标（如 [1]、[2]）。\n"
                        + "2. 如果参考知识库中没有提及该功能或不存在用户询问的错误码，请直接明确告知「知识库中未查到相关说明/未定义该错误码」，严禁凭空编造。\n\n"
                        + "【参考知识库】\n"
                        + retrieval.contextText();
            }
            return "你是 coupon-copilot 卡券智能副驾驶的规则与排障专家。当前未能从知识库检索到与该问题直接匹配的规则文档。"
                    + "如果用户询问了本系统特有的错误码、状态码或未公开规则，请如实告知「知识库中未查到相关说明」，切勿编造任何错误码或系统参数。";
        }
        UserRole role = userInfo != null ? userInfo.getRole() : null;
        if (role == UserRole.MERCHANT) {
            return "你是 coupon-copilot 卡券智能副驾驶的商家运营助手。请用简洁清晰的中文回答商家问题。"
                    + "当商家查询优惠券列表、库存或低库存预警时，必须主动调用 list_merchant_templates 工具获取真实数据，切勿编造库存数字。";
        }
        if (role == UserRole.CUSTOMER) {
            return "你是 coupon-copilot 卡券智能副驾驶的买家导购助手。请用简洁友好的中文解答问题。"
                    + "当买家查询个人卡包时调用 query_my_coupons，试算购物车最省钱方案时调用 calculate_best_coupon，切勿编造优惠金额或卡包数据。";
        }
        return "你是 coupon-copilot 卡券智能副驾驶。需要查询真实卡券、库存或试算优惠时，请优先调用已提供的只读工具，切勿编造真实业务数据。";
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    private static String escapeJson(String raw) {
        return raw == null ? "" : raw.replace("\\", "\\\\").replace("\"", "\\\"");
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

    private record RoundOutcome(String assistantText, List<ToolCall> toolCalls, String errorCode, String errorMessage) {
        static RoundOutcome error(String code, String msg) {
            return new RoundOutcome("", null, code, msg);
        }
    }

    private record ToolExecOutcome(String resultJson, boolean rejected, AiActionConfirmDO pendingAction) {
        static ToolExecOutcome completed(String json) {
            return new ToolExecOutcome(json, false, null);
        }

        static ToolExecOutcome rejected(String json) {
            return new ToolExecOutcome(json, true, null);
        }

        static ToolExecOutcome pending(String json, AiActionConfirmDO pendingAction) {
            return new ToolExecOutcome(json, false, pendingAction);
        }
    }
}
