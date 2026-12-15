package com.couponcopilot.ai.service;

import com.couponcopilot.ai.config.AiAgentProperties;
import com.couponcopilot.ai.config.AiModelProperties;
import com.couponcopilot.ai.dto.req.ChatStreamReqDTO;
import com.couponcopilot.ai.dto.resp.CitationDTO;
import com.couponcopilot.ai.llm.LlmClient;
import com.couponcopilot.ai.llm.LlmStreamHandler;
import com.couponcopilot.ai.llm.LlmStreamRequest;
import com.couponcopilot.ai.rag.RagRetrievalService;
import com.couponcopilot.ai.rag.intent.IntentRouter;
import com.couponcopilot.ai.rag.rewrite.QueryRewriter;
import com.couponcopilot.ai.tool.AgentTool;
import com.couponcopilot.ai.tool.ToolRegistry;
import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiChatRagRoutingTest {

    @Mock
    private LlmClient llmClient;
    @Mock
    private AiActionConfirmService actionConfirmService;
    @Mock
    private ChatMemoryService chatMemoryService;
    @Mock
    private QueryRewriter queryRewriter;
    @Mock
    private RagRetrievalService ragRetrievalService;
    @Mock
    private AiTraceLogService aiTraceLogService;

    private ThreadPoolExecutor executor;
    private AiChatService chatService;

    @BeforeEach
    void setUp() {
        executor = new ThreadPoolExecutor(2, 2, 10, TimeUnit.SECONDS, new LinkedBlockingQueue<>(16));
        AgentTool merchantTool = mock(AgentTool.class);
        when(merchantTool.name()).thenReturn("list_merchant_templates");
        lenient().when(merchantTool.description()).thenReturn("查询商家模板");
        lenient().when(merchantTool.parametersSchema()).thenReturn(Map.of("type", "object", "properties", Map.of()));
        lenient().when(merchantTool.allowedRoles()).thenReturn(Set.of(UserRole.MERCHANT));

        ToolRegistry toolRegistry = new ToolRegistry(List.of(merchantTool));
        AiModelProperties modelProps = new AiModelProperties();
        AiAgentProperties agentProps = new AiAgentProperties();

        chatService = new AiChatService(
                llmClient, modelProps, agentProps, toolRegistry, actionConfirmService,
                chatMemoryService, new IntentRouter(), queryRewriter, ragRetrievalService,
                aiTraceLogService, executor, new ObjectMapper());

        when(llmClient.getModelName()).thenReturn("qwen3.5:9b");
        when(llmClient.streamChat(any(LlmStreamRequest.class), any(LlmStreamHandler.class))).thenAnswer(inv -> {
            LlmStreamHandler handler = inv.getArgument(1);
            handler.onDelta("测试回答[1]");
            handler.onUsage(120, 35);
            handler.onComplete();
            return (Runnable) () -> {};
        });
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
        executor.shutdownNow();
    }

    @Test
    void shouldTriggerRagAndPassNoToolsForQaIntent() throws Exception {
        UserContext.set(UserInfo.builder().role(UserRole.MERCHANT).userId(2001L).shopId(1001L).build());
        when(chatMemoryService.ensureSession(anyString(), any(), anyString())).thenReturn(true);
        when(chatMemoryService.loadRecentMessages(anyString())).thenReturn(List.of());
        CitationDTO citation = CitationDTO.builder()
                .index(1).chunkId("c1").docId(10L).docName("01-rules.md")
                .sectionTitle("叠加规则").snippet("同笔订单不可叠加").score(0.88).build();
        when(queryRewriter.rewrite("满减券和折扣券能叠加吗？", List.of())).thenReturn("满减券和折扣券能叠加吗？");
        when(ragRetrievalService.retrieve("满减券和折扣券能叠加吗？"))
                .thenReturn(new RagRetrievalService.RagRetrievalResult(List.of(citation), "[1] 同笔订单不可叠加"));

        ChatStreamReqDTO req = new ChatStreamReqDTO();
        req.setSessionId("s-qa");
        req.setMessage("满减券和折扣券能叠加吗？");
        chatService.streamChat(req);
        Thread.sleep(200);

        verify(ragRetrievalService).retrieve("满减券和折扣券能叠加吗？");
        ArgumentCaptor<LlmStreamRequest> captor = ArgumentCaptor.forClass(LlmStreamRequest.class);
        verify(llmClient).streamChat(captor.capture(), any());
        assertThat(captor.getValue().getTools()).isEmpty();
        assertThat(captor.getValue().getMessages().get(0).getContent()).contains("【参考知识库】", "同笔订单不可叠加");
        verify(chatMemoryService).saveAssistantMessage(eq("s-qa"), eq("测试回答[1]"), any(), eq(List.of(citation)));
        verify(aiTraceLogService).recordTrace(
                anyString(), eq("s-qa"), eq(2001L), eq("满减券和折扣券能叠加吗？"), eq("满减券和折扣券能叠加吗？"),
                eq("QA"), eq(List.of(citation)), any(), eq("qwen3.5:9b"),
                any(Long.class), any(Long.class), eq(120), eq(35), eq("SUCCESS"), eq(null));
    }

    @Test
    void shouldSkipRagAndPassToolsForActionIntent() throws Exception {
        UserContext.set(UserInfo.builder().role(UserRole.MERCHANT).userId(2001L).shopId(1001L).build());
        when(chatMemoryService.ensureSession(anyString(), any(), anyString())).thenReturn(false);

        ChatStreamReqDTO req = new ChatStreamReqDTO();
        req.setMessage("帮我查一下店铺里库存低于 100 的优惠券有哪些");
        chatService.streamChat(req);
        Thread.sleep(200);

        verify(queryRewriter, never()).rewrite(anyString(), any());
        verify(ragRetrievalService, never()).retrieve(anyString());
        ArgumentCaptor<LlmStreamRequest> captor = ArgumentCaptor.forClass(LlmStreamRequest.class);
        verify(llmClient).streamChat(captor.capture(), any());
        assertThat(captor.getValue().getTools()).hasSize(1);
    }

    @Test
    void shouldUseRewrittenQueryForMultiTurnQaRetrieval() throws Exception {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(3001L).build());
        when(chatMemoryService.ensureSession(anyString(), any(), anyString())).thenReturn(true);
        List<com.couponcopilot.ai.llm.ChatMessage> history = List.of(
                com.couponcopilot.ai.llm.ChatMessage.user("满减券规则是什么？"),
                com.couponcopilot.ai.llm.ChatMessage.assistant("门槛必须大于减免额。")
        );
        when(chatMemoryService.loadRecentMessages("s-mt")).thenReturn(history);
        when(queryRewriter.rewrite("那它退款后会退吗？", history)).thenReturn("满减券退款后会退回卡包吗？");
        when(ragRetrievalService.retrieve("满减券退款后会退回卡包吗？"))
                .thenReturn(RagRetrievalService.RagRetrievalResult.empty());

        ChatStreamReqDTO req = new ChatStreamReqDTO();
        req.setSessionId("s-mt");
        req.setMessage("那它退款后会退吗？");
        chatService.streamChat(req);
        Thread.sleep(200);

        verify(ragRetrievalService).retrieve("满减券退款后会退回卡包吗？");
    }

    @Test
    void shouldSkipBothRagAndToolsForChatIntent() throws Exception {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(3001L).build());
        when(chatMemoryService.ensureSession(anyString(), any(), anyString())).thenReturn(false);

        ChatStreamReqDTO req = new ChatStreamReqDTO();
        req.setMessage("你好，你能帮我做什么？");
        chatService.streamChat(req);
        Thread.sleep(200);

        verify(ragRetrievalService, never()).retrieve(anyString());
        ArgumentCaptor<LlmStreamRequest> captor = ArgumentCaptor.forClass(LlmStreamRequest.class);
        verify(llmClient).streamChat(captor.capture(), any());
        assertThat(captor.getValue().getTools()).isEmpty();
    }
}
