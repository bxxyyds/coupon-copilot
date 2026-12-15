package com.couponcopilot.ai.controller;

import com.couponcopilot.ai.dto.resp.AiTraceRespDTO;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.ai.service.AiTraceLogService;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.common.web.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AiTraceControllerTest {

    @Mock
    private AiTraceLogService traceLogService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new AiTraceController(traceLogService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldReturnTraceDetailById() throws Exception {
        when(traceLogService.getByTraceId("trace-123")).thenReturn(AiTraceRespDTO.builder()
                .traceId("trace-123")
                .intent("QA")
                .rewriteQuery("满减券退款后会退回卡包吗？")
                .promptTokens(320)
                .completionTokens(64)
                .status("SUCCESS")
                .build());

        mockMvc.perform(get("/api/ai/trace/trace-123"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.traceId").value("trace-123"))
                .andExpect(jsonPath("$.data.intent").value("QA"))
                .andExpect(jsonPath("$.data.promptTokens").value(320));
    }

    @Test
    void shouldReturnB000408WhenTraceNotFound() throws Exception {
        when(traceLogService.getByTraceId("not-exist"))
                .thenThrow(new ServiceException(AiErrorCode.AI_TRACE_NOT_FOUND));

        mockMvc.perform(get("/api/ai/trace/not-exist"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("B000408"));
    }
}
