package com.couponcopilot.ai.service;

import com.couponcopilot.ai.dao.entity.AiTraceLogDO;
import com.couponcopilot.ai.dao.mapper.AiTraceLogMapper;
import com.couponcopilot.ai.dto.resp.AiTraceRespDTO;
import com.couponcopilot.ai.dto.resp.CitationDTO;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.common.exception.ServiceException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiTraceLogServiceTest {

    @Mock
    private AiTraceLogMapper mapper;

    private AiTraceLogService service;

    @BeforeEach
    void setUp() {
        service = new AiTraceLogService(mapper, new ObjectMapper());
    }

    @Test
    void shouldPersistAndReadTraceLog() {
        CitationDTO hit = CitationDTO.builder()
                .index(1).chunkId("c1").docId(10L).docName("01-rules.md")
                .sectionTitle("叠加原则").snippet("不可叠加").score(0.85).build();

        service.recordTrace("trace-001", "s-1", 2001L,
                "那它退款后会退吗？", "满减券退款后会退回卡包吗？", "QA",
                List.of(hit), List.of(Map.of("toolName", "list_merchant_templates", "status", "completed")),
                "qwen3.5:9b", 320L, 1250L, 480, 95, "SUCCESS", null);

        ArgumentCaptor<AiTraceLogDO> captor = ArgumentCaptor.forClass(AiTraceLogDO.class);
        verify(mapper).insert(captor.capture());
        AiTraceLogDO saved = captor.getValue();
        assertThat(saved.getTraceId()).isEqualTo("trace-001");
        assertThat(saved.getIntent()).isEqualTo("QA");
        assertThat(saved.getPromptTokens()).isEqualTo(480);
        assertThat(saved.getCompletionTokens()).isEqualTo(95);
        assertThat(saved.getRagHitsJson()).contains("01-rules.md");

        when(mapper.selectById("trace-001")).thenReturn(saved);
        AiTraceRespDTO resp = service.getByTraceId("trace-001");
        assertThat(resp.getTraceId()).isEqualTo("trace-001");
        assertThat(resp.getRewriteQuery()).isEqualTo("满减券退款后会退回卡包吗？");
        assertThat(resp.getRagHits().get(0).path("docName").asText()).isEqualTo("01-rules.md");
        assertThat(resp.getMcpCalls().get(0).path("toolName").asText()).isEqualTo("list_merchant_templates");
    }

    @Test
    void shouldNotThrowWhenPersistFails() {
        doThrow(new RuntimeException("DB down")).when(mapper).insert(any(AiTraceLogDO.class));

        assertThatCode(() -> service.recordTrace(
                "trace-err", "s-1", 2001L, "q", "q", "QA",
                List.of(), List.of(), "qwen3.5:9b", 10, 20, 0, 0, "SUCCESS", null))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldThrowNotFoundForUnknownTraceId() {
        when(mapper.selectById("missing")).thenReturn(null);

        assertThatThrownBy(() -> service.getByTraceId("missing"))
                .isInstanceOf(ServiceException.class)
                .satisfies(ex -> assertThat(((ServiceException) ex).getErrorCode())
                        .isEqualTo(AiErrorCode.AI_TRACE_NOT_FOUND.code()));
    }
}
