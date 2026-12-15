package com.couponcopilot.ai.controller;

import com.couponcopilot.ai.dto.resp.KbDocumentRespDTO;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.ai.service.KbDocumentService;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.common.web.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class KbDocumentControllerTest {

    @Mock
    private KbDocumentService kbDocumentService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new KbDocumentController(kbDocumentService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldUploadListAndDeleteDocuments() throws Exception {
        KbDocumentRespDTO dto = KbDocumentRespDTO.builder()
                .id(2132405465335664641L)
                .docName("01-rules.md")
                .docType("markdown")
                .chunkCount(5)
                .status(1)
                .build();
        when(kbDocumentService.upload(any())).thenReturn(dto);
        when(kbDocumentService.listDocuments()).thenReturn(List.of(dto));

        MockMultipartFile file = new MockMultipartFile(
                "file", "01-rules.md", "text/markdown", "# 规则".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/ai/kb/upload").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"))
                .andExpect(jsonPath("$.data.id").value("2132405465335664641"))
                .andExpect(jsonPath("$.data.chunkCount").value(5));

        mockMvc.perform(get("/api/ai/kb/list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].docName").value("01-rules.md"));

        mockMvc.perform(delete("/api/ai/kb/2132405465335664641"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("0"));
        verify(kbDocumentService).deleteDocument(2132405465335664641L);
    }

    @Test
    void shouldReturnDuplicateErrorCode() throws Exception {
        when(kbDocumentService.upload(any()))
                .thenThrow(new ServiceException(AiErrorCode.KB_DOCUMENT_DUPLICATE));

        MockMultipartFile file = new MockMultipartFile(
                "file", "dup.md", "text/markdown", "# 重复".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/ai/kb/upload").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("B000501"));
    }
}
