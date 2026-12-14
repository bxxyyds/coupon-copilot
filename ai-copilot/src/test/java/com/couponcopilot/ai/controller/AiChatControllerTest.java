package com.couponcopilot.ai.controller;

import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.ai.llm.LlmClient;
import com.couponcopilot.ai.llm.LlmStreamHandler;
import com.couponcopilot.ai.llm.LlmStreamRequest;
import com.couponcopilot.ai.llm.ToolCall;
import com.couponcopilot.ai.tool.CouponCoreClient;
import com.couponcopilot.ai.tool.ToolExecutionContext;
import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.result.Result;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AiChatControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private LlmClient llmClient;

    @MockitoBean
    private CouponCoreClient couponCoreClient;

    @AfterEach
    void tearDown() {
        UserContext.clear();
        MDC.clear();
    }

    @Test
    void shouldReturnHealthWithTraceId() throws Exception {
        mockMvc.perform(get("/api/ai/health"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Trace-Id", not(emptyOrNullString())))
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.service").value("ai-copilot"))
                .andExpect(jsonPath("$.data.status").value("UP"));

        assertNull(UserContext.get());
        assertNull(MDC.get(Result.TRACE_ID_MDC_KEY));
    }

    @Test
    void shouldRejectBlankMessageWithClientErrorResult() throws Exception {
        mockMvc.perform(post("/api/ai/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"   \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("A000001"))
                .andExpect(jsonPath("$.message", containsString("消息内容不能为空")));

        assertNull(UserContext.get());
    }

    @Test
    void shouldStreamThinkingDeltaAndDoneEvents() throws Exception {
        when(llmClient.getModelName()).thenReturn("qwen3.5:9b");
        doAnswer(invocation -> {
            LlmStreamHandler handler = invocation.getArgument(1);
            handler.onDelta("你好，");
            handler.onDelta("欢迎使用卡券助手");
            handler.onComplete();
            return (Runnable) () -> {};
        }).when(llmClient).streamChat(any(LlmStreamRequest.class), any(LlmStreamHandler.class));

        MvcResult mvcResult = mockMvc.perform(post("/api/ai/chat/stream")
                        .header("X-Role", "MERCHANT")
                        .header("X-Shop-Id", "1001")
                        .header("X-User-Id", "2001")
                        .header("X-Trace-Id", "trace-step13-ok")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"sess-1\",\"message\":\"你好\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        MvcResult completed = mockMvc.perform(asyncDispatch(mvcResult))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Trace-Id", "trace-step13-ok"))
                .andReturn();

        String body = completed.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(body.contains("event:thinking"));
        assertTrue(body.contains("event:delta"));
        assertTrue(body.contains("你好，"));
        assertTrue(body.contains("欢迎使用卡券助手"));
        assertTrue(body.contains("event:done"));
        assertTrue(body.contains("trace-step13-ok"));
        assertTrue(body.contains("qwen3.5:9b"));
        assertNull(UserContext.get());
        assertNull(MDC.get(Result.TRACE_ID_MDC_KEY));
    }

    @Test
    void shouldEmitErrorEventWhenLlmFails() throws Exception {
        when(llmClient.getModelName()).thenReturn("qwen3.5:9b");
        doAnswer(invocation -> {
            LlmStreamHandler handler = invocation.getArgument(1);
            handler.onError(AiErrorCode.AI_AUTH_FAILED.code(), AiErrorCode.AI_AUTH_FAILED.message());
            return (Runnable) () -> {};
        }).when(llmClient).streamChat(any(LlmStreamRequest.class), any(LlmStreamHandler.class));

        MvcResult mvcResult = mockMvc.perform(post("/api/ai/chat/stream")
                        .header("X-Role", "CUSTOMER")
                        .header("X-User-Id", "3001")
                        .header("X-Trace-Id", "trace-step13-err")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"帮我看看券\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        MvcResult completed = mockMvc.perform(asyncDispatch(mvcResult))
                .andExpect(status().isOk())
                .andReturn();

        String body = completed.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(body.contains("event:thinking"));
        assertTrue(body.contains("event:error"));
        assertTrue(body.contains("C000102"));
        assertTrue(body.contains("trace-step13-err"));
        assertNull(UserContext.get());
        assertNull(MDC.get(Result.TRACE_ID_MDC_KEY));
    }

    @Test
    void shouldExecuteFunctionCallingLoopAndStreamFinalAnswer() throws Exception {
        when(llmClient.getModelName()).thenReturn("qwen3.5:9b");
        when(couponCoreClient.get(eq("/api/coupon/admin/template/page"), any(Map.class), any(ToolExecutionContext.class)))
                .thenReturn("{\"code\":\"0\",\"data\":{\"total\":1,\"records\":[{\"name\":\"双12满200减30\",\"stock\":8}]}}");

        AtomicInteger round = new AtomicInteger(0);
        doAnswer(invocation -> {
            LlmStreamHandler handler = invocation.getArgument(1);
            if (round.incrementAndGet() == 1) {
                handler.onToolCalls(List.of(ToolCall.builder()
                        .id("call_1")
                        .function(ToolCall.FunctionCall.builder()
                                .name("list_merchant_templates")
                                .arguments("{\"maxStock\":100}")
                                .build())
                        .build()));
            } else {
                handler.onDelta("您有 1 张低库存券：双12满200减30（剩余 8 张）。");
                handler.onComplete();
            }
            return (Runnable) () -> {};
        }).when(llmClient).streamChat(any(LlmStreamRequest.class), any(LlmStreamHandler.class));

        MvcResult mvcResult = mockMvc.perform(post("/api/ai/chat/stream")
                        .header("X-Role", "MERCHANT")
                        .header("X-Shop-Id", "1001")
                        .header("X-User-Id", "2001")
                        .header("X-Trace-Id", "trace-step14-fc")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"我有哪些券快没库存了\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        MvcResult completed = mockMvc.perform(asyncDispatch(mvcResult))
                .andExpect(status().isOk())
                .andReturn();

        String body = completed.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(2, round.get());
        assertTrue(body.contains("event:thinking"));
        assertTrue(body.contains("event:tool_call"));
        assertTrue(body.contains("list_merchant_templates"));
        assertTrue(body.contains("event:delta"));
        assertTrue(body.contains("双12满200减30"));
        assertTrue(body.contains("event:done"));
        assertNull(UserContext.get());
    }

    @Test
    void shouldAbortWhenFunctionCallingExceedsMaxIterations() throws Exception {
        when(llmClient.getModelName()).thenReturn("qwen3.5:9b");
        when(couponCoreClient.get(eq("/api/coupon/admin/template/page"), any(Map.class), any(ToolExecutionContext.class)))
                .thenReturn("{\"code\":\"0\",\"data\":{\"total\":0,\"records\":[]}}");

        AtomicInteger round = new AtomicInteger(0);
        doAnswer(invocation -> {
            round.incrementAndGet();
            LlmStreamHandler handler = invocation.getArgument(1);
            handler.onToolCalls(List.of(ToolCall.builder()
                    .id("call_loop_" + round.get())
                    .function(ToolCall.FunctionCall.builder()
                            .name("list_merchant_templates")
                            .arguments("{}")
                            .build())
                    .build()));
            return (Runnable) () -> {};
        }).when(llmClient).streamChat(any(LlmStreamRequest.class), any(LlmStreamHandler.class));

        MvcResult mvcResult = mockMvc.perform(post("/api/ai/chat/stream")
                        .header("X-Role", "MERCHANT")
                        .header("X-Shop-Id", "1001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"一直查券\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        MvcResult completed = mockMvc.perform(asyncDispatch(mvcResult))
                .andExpect(status().isOk())
                .andReturn();

        String body = completed.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(5, round.get());
        assertTrue(body.contains("event:error"));
        assertTrue(body.contains("B000402"));
        assertNull(UserContext.get());
    }
}
