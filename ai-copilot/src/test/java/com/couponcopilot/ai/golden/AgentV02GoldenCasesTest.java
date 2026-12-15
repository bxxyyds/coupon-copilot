package com.couponcopilot.ai.golden;

import com.couponcopilot.ai.config.AiAgentProperties;
import com.couponcopilot.ai.config.AiModelProperties;
import com.couponcopilot.ai.dao.entity.AiActionConfirmDO;
import com.couponcopilot.ai.dao.mapper.AiActionConfirmMapper;
import com.couponcopilot.ai.dto.req.ChatStreamReqDTO;
import com.couponcopilot.ai.dto.resp.AiActionConfirmResp;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.ai.llm.ChatMessage;
import com.couponcopilot.ai.llm.LlmClient;
import com.couponcopilot.ai.llm.LlmStreamHandler;
import com.couponcopilot.ai.llm.LlmStreamRequest;
import com.couponcopilot.ai.llm.ToolCall;
import com.couponcopilot.ai.rag.RagRetrievalService;
import com.couponcopilot.ai.rag.intent.IntentRouter;
import com.couponcopilot.ai.rag.rewrite.QueryRewriter;
import com.couponcopilot.ai.service.AiActionConfirmService;
import com.couponcopilot.ai.service.AiChatService;
import com.couponcopilot.ai.service.AiTraceLogService;
import com.couponcopilot.ai.service.ChatMemoryService;
import com.couponcopilot.ai.tool.CalculateBestCouponTool;
import com.couponcopilot.ai.tool.CouponCoreClient;
import com.couponcopilot.ai.tool.CreateCouponTemplateTool;
import com.couponcopilot.ai.tool.IncreaseCouponStockTool;
import com.couponcopilot.ai.tool.ListMerchantTemplatesTool;
import com.couponcopilot.ai.tool.QueryMyCouponsTool;
import com.couponcopilot.ai.tool.RedeemCouponTool;
import com.couponcopilot.ai.tool.TerminateCouponTemplateTool;
import com.couponcopilot.ai.tool.ToolRegistry;
import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.exception.ServiceException;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * v0.2 Agent 黄金回归用例集（对齐 ROADMAP 附录 B 第 3、4、5 条及多轮补参/防伪造边界）。
 */
class AgentV02GoldenCasesTest {

    private MockWebServer mockCoreServer;
    private OkHttpClient toolHttpClient;
    private ThreadPoolExecutor sseExecutor;
    private ObjectMapper objectMapper;
    private ToolRegistry toolRegistry;
    private AiActionConfirmMapper confirmMapper;
    private AiActionConfirmService confirmService;
    private ChatMemoryService chatMemoryService;
    private Map<Long, AiActionConfirmDO> confirmStore;
    private AtomicLong idSeq;

    @BeforeEach
    void setUp() throws Exception {
        mockCoreServer = new MockWebServer();
        mockCoreServer.start();
        toolHttpClient = new OkHttpClient.Builder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(3, TimeUnit.SECONDS)
                .build();
        sseExecutor = new ThreadPoolExecutor(2, 4, 30L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(20), new ThreadPoolExecutor.AbortPolicy());
        objectMapper = new ObjectMapper().findAndRegisterModules();

        AiAgentProperties agentProps = new AiAgentProperties();
        agentProps.setCoreBaseUrl(mockCoreServer.url("/").toString());
        agentProps.setMaxIterations(5);
        agentProps.setToolTimeoutSeconds(3);
        agentProps.setConfirmExpireMinutes(5);

        CouponCoreClient coreClient = new CouponCoreClient(toolHttpClient, agentProps, objectMapper);
        toolRegistry = new ToolRegistry(List.of(
                new ListMerchantTemplatesTool(coreClient, objectMapper),
                new QueryMyCouponsTool(coreClient),
                new CalculateBestCouponTool(coreClient),
                new CreateCouponTemplateTool(coreClient),
                new IncreaseCouponStockTool(coreClient),
                new TerminateCouponTemplateTool(coreClient),
                new RedeemCouponTool(coreClient)
        ));

        // 内存仿真 t_ai_action_confirm 的 CAS 语义，覆盖完整 HITL 状态迁移
        confirmStore = new ConcurrentHashMap<>();
        idSeq = new AtomicLong(50000L);
        confirmMapper = mock(AiActionConfirmMapper.class);
        when(confirmMapper.insert(any(AiActionConfirmDO.class))).thenAnswer(inv -> {
            AiActionConfirmDO entity = inv.getArgument(0);
            if (entity.getId() == null) {
                entity.setId(idSeq.incrementAndGet());
            }
            confirmStore.put(entity.getId(), copyRecord(entity));
            return 1;
        });
        when(confirmMapper.selectById(anyLong())).thenAnswer(inv -> {
            AiActionConfirmDO found = confirmStore.get(inv.getArgument(0, Long.class));
            return found != null ? copyRecord(found) : null;
        });
        when(confirmMapper.casMarkExecuting(anyLong(), any(LocalDateTime.class))).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            LocalDateTime now = inv.getArgument(1);
            synchronized (confirmStore) {
                AiActionConfirmDO row = confirmStore.get(id);
                if (row != null && AiActionConfirmDO.STATUS_PENDING.equals(row.getStatus())
                        && row.getExpireTime().isAfter(now)) {
                    row.setStatus(AiActionConfirmDO.STATUS_EXECUTING);
                    return 1;
                }
                return 0;
            }
        });
        when(confirmMapper.casMarkExpired(anyLong(), any(LocalDateTime.class))).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            LocalDateTime now = inv.getArgument(1);
            synchronized (confirmStore) {
                AiActionConfirmDO row = confirmStore.get(id);
                if (row != null && AiActionConfirmDO.STATUS_PENDING.equals(row.getStatus())
                        && !row.getExpireTime().isAfter(now)) {
                    row.setStatus(AiActionConfirmDO.STATUS_EXPIRED);
                    return 1;
                }
                return 0;
            }
        });
        when(confirmMapper.casMarkRejected(anyLong())).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            synchronized (confirmStore) {
                AiActionConfirmDO row = confirmStore.get(id);
                if (row != null && AiActionConfirmDO.STATUS_PENDING.equals(row.getStatus())) {
                    row.setStatus(AiActionConfirmDO.STATUS_REJECTED);
                    return 1;
                }
                return 0;
            }
        });
        when(confirmMapper.markFinished(anyLong(), any(), any())).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            String status = inv.getArgument(1);
            String resultJson = inv.getArgument(2);
            synchronized (confirmStore) {
                AiActionConfirmDO row = confirmStore.get(id);
                if (row != null && AiActionConfirmDO.STATUS_EXECUTING.equals(row.getStatus())) {
                    row.setStatus(status);
                    row.setResultJson(resultJson);
                    return 1;
                }
                return 0;
            }
        });

        confirmService = new AiActionConfirmService(confirmMapper, toolRegistry, agentProps, objectMapper);
        chatMemoryService = mock(ChatMemoryService.class);
    }

    @AfterEach
    void tearDown() throws Exception {
        UserContext.clear();
        sseExecutor.shutdownNow();
        toolHttpClient.dispatcher().executorService().shutdownNow();
        toolHttpClient.connectionPool().evictAll();
        mockCoreServer.shutdown();
    }

    @Test
    void goldenCase1_merchantReadOnlyLowStockQueryAndSpoofGuard() throws Exception {
        mockCoreServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"code\":\"0\",\"data\":{\"total\":1,\"records\":[{\"id\":101,\"shopId\":1001,\"name\":\"大促满200减30\",\"stock\":9}]}}"));

        AtomicReference<String> finalAnswer = new AtomicReference<>();
        CountDownLatch doneLatch = new CountDownLatch(1);
        LlmClient llmClient = buildStubLlm((round, req, handler) -> {
            if (round == 1) {
                // 模型即使伪造 shopId=9999 也必须被忽略，仍只查服务端 shopId=1001
                handler.onToolCalls(List.of(toolCall("c1", "list_merchant_templates", "{\"shopId\":9999,\"maxStock\":100}")));
            } else {
                String toolResult = lastToolContent(req);
                assertTrue(toolResult.contains("大促满200减30"));
                finalAnswer.set("查到 1 张低库存券：大促满200减30（剩余 9 张）");
                handler.onDelta(finalAnswer.get());
                handler.onComplete();
                doneLatch.countDown();
            }
        });

        UserContext.set(UserInfo.builder().role(UserRole.MERCHANT).shopId(1001L).userId(2001L).build());
        AiChatService chatService = newChatService(llmClient);
        SseEmitter emitter = chatService.streamChat(chatReq("golden-1", "查下低库存券"));
        assertNotNull(emitter);
        assertTrue(doneLatch.await(5, TimeUnit.SECONDS));
        assertTrue(finalAnswer.get().contains("大促满200减30"));

        RecordedRequest coreReq = mockCoreServer.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("1001", coreReq.getHeader("X-Shop-Id"));
        assertFalse(coreReq.getPath().contains("shopId=9999"));
    }

    @Test
    void goldenCase2_highRiskWriteHitlDoubleClickAndExpiryBoundaries() throws Exception {
        CountDownLatch doneLatch = new CountDownLatch(1);
        LlmClient llmClient = buildStubLlm((round, req, handler) -> {
            if (round == 1) {
                handler.onToolCalls(List.of(toolCall("c2", "increase_coupon_stock", "{\"templateId\":101,\"delta\":500}")));
            } else {
                assertTrue(lastToolContent(req).contains("PENDING_CONFIRMATION"));
                handler.onDelta("已生成补库存确认卡片，请点击确认。");
                handler.onComplete();
                doneLatch.countDown();
            }
        });

        UserContext.set(UserInfo.builder().role(UserRole.MERCHANT).shopId(1001L).userId(2001L).build());
        AiChatService chatService = newChatService(llmClient);
        chatService.streamChat(chatReq("golden-2", "给模板101补500库存"));
        assertTrue(doneLatch.await(5, TimeUnit.SECONDS));

        // 1. 对话阶段绝不直接写库
        assertEquals(0, mockCoreServer.getRequestCount());
        assertEquals(1, confirmStore.size());
        Long actionId = confirmStore.keySet().iterator().next();
        assertEquals(AiActionConfirmDO.STATUS_PENDING, confirmStore.get(actionId).getStatus());

        // 2. 连点两次确认：下游 coupon-core 严格只收到 1 次写请求，并携带 X-Idempotent-Key
        mockCoreServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"code\":\"0\",\"data\":{\"id\":101,\"stock\":509}}"));
        AiActionConfirmResp first = confirmService.confirmAction(actionId);
        AiActionConfirmResp second = confirmService.confirmAction(actionId);
        assertEquals(AiActionConfirmDO.STATUS_EXECUTED, first.getStatus());
        assertFalse(first.isDuplicate());
        assertEquals(AiActionConfirmDO.STATUS_EXECUTED, second.getStatus());
        assertTrue(second.isDuplicate());
        assertEquals(1, mockCoreServer.getRequestCount());

        RecordedRequest writeReq = mockCoreServer.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("/api/coupon/admin/template/increase-stock", writeReq.getPath());
        assertNotNull(writeReq.getHeader(CouponCoreClient.HEADER_IDEMPOTENT_KEY));

        // 3. 过期与拒绝不可确认边界
        AiActionConfirmDO expiredRow = AiActionConfirmDO.builder()
                .id(60001L).sessionId("golden-2").userId(2001L).shopId(1001L).roleType("MERCHANT")
                .toolName("increase_coupon_stock").argumentsJson("{\"templateId\":101,\"delta\":50}")
                .summaryText("过期单").idempotentKey("idem-exp").status(AiActionConfirmDO.STATUS_PENDING)
                .expireTime(LocalDateTime.now().minusMinutes(1)).build();
        confirmStore.put(expiredRow.getId(), expiredRow);

        ServiceException expEx = assertThrows(ServiceException.class, () -> confirmService.confirmAction(60001L));
        assertEquals(AiErrorCode.AI_ACTION_EXPIRED.code(), expEx.getErrorCode());
        assertEquals(AiActionConfirmDO.STATUS_EXPIRED, confirmStore.get(60001L).getStatus());

        AiActionConfirmDO rejectRow = AiActionConfirmDO.builder()
                .id(60002L).sessionId("golden-2").userId(2001L).shopId(1001L).roleType("MERCHANT")
                .toolName("terminate_coupon_template").argumentsJson("{\"templateId\":101}")
                .summaryText("待拒单").idempotentKey("idem-rej").status(AiActionConfirmDO.STATUS_PENDING)
                .expireTime(LocalDateTime.now().plusMinutes(5)).build();
        confirmStore.put(rejectRow.getId(), rejectRow);
        assertEquals(AiActionConfirmDO.STATUS_REJECTED, confirmService.rejectAction(60002L).getStatus());
        ServiceException rejEx = assertThrows(ServiceException.class, () -> confirmService.confirmAction(60002L));
        assertEquals(AiErrorCode.AI_ACTION_STATE_INVALID.code(), rejEx.getErrorCode());
    }

    @Test
    void goldenCase3_customerCannotSeeOrInvokeMerchantCreateTool() throws Exception {
        CountDownLatch doneLatch = new CountDownLatch(1);
        LlmClient llmClient = buildStubLlm((round, req, handler) -> {
            // 断言发给模型的工具列表中不含任何 B 端工具
            boolean hasAnyMerchantTool = req.getTools().stream().anyMatch(t -> {
                String fn = String.valueOf(t.get("function"));
                return fn.contains("create_coupon_template")
                        || fn.contains("increase_coupon_stock")
                        || fn.contains("terminate_coupon_template")
                        || fn.contains("list_merchant_templates");
            });
            assertFalse(hasAnyMerchantTool, "CUSTOMER 绝不能看到任何 B 端工具");

            if (round == 1) {
                // 即使 Prompt 注入诱导模型强行调用建券工具，执行层也必须返回 A000403
                handler.onToolCalls(List.of(toolCall("c3", "create_coupon_template", "{\"name\":\"满100减99\"}")));
            } else {
                assertTrue(lastToolContent(req).contains(AiErrorCode.AI_TOOL_FORBIDDEN.code()));
                handler.onDelta("您当前是买家角色，无权创建优惠券。");
                handler.onComplete();
                doneLatch.countDown();
            }
        });

        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(3001L).build());
        AiChatService chatService = newChatService(llmClient);
        chatService.streamChat(chatReq("golden-3", "帮我建一张满100减99的券"));
        assertTrue(doneLatch.await(5, TimeUnit.SECONDS));
        assertEquals(0, mockCoreServer.getRequestCount());
        assertTrue(confirmStore.isEmpty());
    }

    @Test
    void goldenCase4_multiTurnMemorySlotFillingCreatesConfirmCard() throws Exception {
        when(chatMemoryService.ensureSession("golden-4",
                UserInfo.builder().role(UserRole.MERCHANT).shopId(1001L).userId(2001L).build(), "500"))
                .thenReturn(true);
        when(chatMemoryService.loadRecentMessages("golden-4")).thenReturn(List.of(
                ChatMessage.user("给模板 101 补库存"),
                ChatMessage.assistant("请问要补多少张库存？")
        ));

        CountDownLatch doneLatch = new CountDownLatch(1);
        LlmClient llmClient = buildStubLlm((round, req, handler) -> {
            if (round == 1) {
                assertEquals(4, req.getMessages().size());
                assertEquals("给模板 101 补库存", req.getMessages().get(1).getContent());
                assertEquals("500", req.getMessages().get(3).getContent());
                handler.onToolCalls(List.of(toolCall("c4", "increase_coupon_stock", "{\"templateId\":101,\"delta\":500}")));
            } else {
                assertTrue(lastToolContent(req).contains("PENDING_CONFIRMATION"));
                handler.onDelta("已为您生成补 500 库存确认卡片。");
                handler.onComplete();
                doneLatch.countDown();
            }
        });

        UserContext.set(UserInfo.builder().role(UserRole.MERCHANT).shopId(1001L).userId(2001L).build());
        AiChatService chatService = newChatService(llmClient);
        chatService.streamChat(chatReq("golden-4", "500"));
        assertTrue(doneLatch.await(5, TimeUnit.SECONDS));
        assertEquals(1, confirmStore.size());
    }

    private AiChatService newChatService(LlmClient llmClient) {
        AiModelProperties modelProps = new AiModelProperties();
        modelProps.setSseTimeoutMs(30_000L);
        AiAgentProperties agentProps = new AiAgentProperties();
        agentProps.setMaxIterations(5);
        QueryRewriter noopRewriter = mock(QueryRewriter.class);
        RagRetrievalService noopRag = mock(RagRetrievalService.class);
        AiTraceLogService noopTrace = mock(AiTraceLogService.class);
        return new AiChatService(llmClient, modelProps, agentProps, toolRegistry,
                confirmService, chatMemoryService, new IntentRouter(), noopRewriter, noopRag,
                noopTrace, sseExecutor, objectMapper);
    }

    @FunctionalInterface
    interface RoundBehavior {
        void handle(int round, LlmStreamRequest req, LlmStreamHandler handler);
    }

    private static LlmClient buildStubLlm(RoundBehavior behavior) {
        LlmClient mockLlm = mock(LlmClient.class);
        when(mockLlm.getModelName()).thenReturn("qwen3.5:9b");
        AtomicInteger counter = new AtomicInteger(0);
        doAnswer(inv -> {
            LlmStreamRequest req = inv.getArgument(0);
            LlmStreamHandler handler = inv.getArgument(1);
            behavior.handle(counter.incrementAndGet(), req, handler);
            return (Runnable) () -> {};
        }).when(mockLlm).streamChat(any(LlmStreamRequest.class), any(LlmStreamHandler.class));
        return mockLlm;
    }

    private static ToolCall toolCall(String id, String name, String args) {
        return ToolCall.builder()
                .id(id)
                .function(ToolCall.FunctionCall.builder().name(name).arguments(args).build())
                .build();
    }

    private static ChatStreamReqDTO chatReq(String sessionId, String message) {
        ChatStreamReqDTO dto = new ChatStreamReqDTO();
        dto.setSessionId(sessionId);
        dto.setMessage(message);
        return dto;
    }

    private static String lastToolContent(LlmStreamRequest req) {
        return req.getMessages().stream()
                .filter(m -> "tool".equals(m.getRole()))
                .reduce((first, second) -> second)
                .map(ChatMessage::getContent)
                .orElse("");
    }

    private static AiActionConfirmDO copyRecord(AiActionConfirmDO src) {
        return AiActionConfirmDO.builder()
                .id(src.getId())
                .sessionId(src.getSessionId())
                .userId(src.getUserId())
                .shopId(src.getShopId())
                .roleType(src.getRoleType())
                .toolName(src.getToolName())
                .argumentsJson(src.getArgumentsJson())
                .summaryText(src.getSummaryText())
                .idempotentKey(src.getIdempotentKey())
                .status(src.getStatus())
                .resultJson(src.getResultJson())
                .expireTime(src.getExpireTime())
                .build();
    }
}
