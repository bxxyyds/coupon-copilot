package com.couponcopilot.ai.service;

import com.couponcopilot.ai.dao.entity.KbDocumentDO;
import com.couponcopilot.ai.dao.mapper.KbDocumentMapper;
import com.couponcopilot.ai.dto.resp.KbDocumentRespDTO;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.ai.rag.chunk.MarkdownChunker;
import com.couponcopilot.ai.rag.embedding.EmbeddingClient;
import com.couponcopilot.ai.rag.vector.VectorStore;
import com.couponcopilot.common.exception.ClientException;
import com.couponcopilot.common.exception.RemoteException;
import com.couponcopilot.common.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KbDocumentServiceTest {

    @Mock
    private KbDocumentMapper kbDocumentMapper;

    @Mock
    private EmbeddingClient embeddingClient;

    @Mock
    private VectorStore vectorStore;

    private KbDocumentService service;

    @BeforeEach
    void setUp() {
        service = new KbDocumentService(kbDocumentMapper, new MarkdownChunker(), embeddingClient, vectorStore);
    }

    @Test
    void shouldIngestMarkdownDocumentSuccessfully() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "rules.md", "text/markdown",
                "# 规则\n满减券与折扣券互不叠加。".getBytes(StandardCharsets.UTF_8));

        when(kbDocumentMapper.selectOne(any())).thenReturn(null);
        doAnswer(inv -> {
            KbDocumentDO doc = inv.getArgument(0);
            doc.setId(9001L);
            return 1;
        }).when(kbDocumentMapper).insert(any(KbDocumentDO.class));
        when(embeddingClient.embedBatch(anyList())).thenReturn(List.of(new float[]{0.1f, 0.2f, 0.3f}));

        KbDocumentRespDTO resp = service.upload(file);

        assertThat(resp.getId()).isEqualTo(9001L);
        assertThat(resp.getDocName()).isEqualTo("rules.md");
        assertThat(resp.getStatus()).isEqualTo(KbDocumentDO.STATUS_READY);
        assertThat(resp.getChunkCount()).isEqualTo(1);
        verify(vectorStore).ensureCollection(3);
        verify(vectorStore).upsert(anyList());
    }

    @Test
    void shouldRejectDuplicateReadyDocumentBySha256() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "rules.md", "text/markdown",
                "# 规则\n重复内容".getBytes(StandardCharsets.UTF_8));
        when(kbDocumentMapper.selectOne(any())).thenReturn(KbDocumentDO.builder()
                .id(9001L)
                .docName("rules.md")
                .status(KbDocumentDO.STATUS_READY)
                .build());

        assertThatThrownBy(() -> service.upload(file))
                .isInstanceOf(ServiceException.class)
                .satisfies(ex -> assertThat(((ServiceException) ex).getErrorCode())
                        .isEqualTo(AiErrorCode.KB_DOCUMENT_DUPLICATE.code()));

        verify(embeddingClient, never()).embedBatch(anyList());
        verify(vectorStore, never()).upsert(anyList());
    }

    @Test
    void shouldMarkFailedAndCleanupVectorsWhenUpsertThrows() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "rules.md", "text/markdown",
                "# 规则\n测试失败回滚".getBytes(StandardCharsets.UTF_8));

        when(kbDocumentMapper.selectOne(any())).thenReturn(null);
        doAnswer(inv -> {
            KbDocumentDO doc = inv.getArgument(0);
            doc.setId(9002L);
            return 1;
        }).when(kbDocumentMapper).insert(any(KbDocumentDO.class));
        when(embeddingClient.embedBatch(anyList())).thenReturn(List.of(new float[]{0.1f, 0.2f}));
        doThrow(new RemoteException("Qdrant 500", AiErrorCode.AI_VECTOR_STORE_ERROR))
                .when(vectorStore).upsert(anyList());

        assertThatThrownBy(() -> service.upload(file)).isInstanceOf(RemoteException.class);

        verify(vectorStore).deleteByDocId(9002L);
        ArgumentCaptor<KbDocumentDO> captor = ArgumentCaptor.forClass(KbDocumentDO.class);
        verify(kbDocumentMapper).updateById(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(KbDocumentDO.STATUS_FAILED);
    }

    @Test
    void shouldRejectUnsupportedFileExtension() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "bad.exe", "application/octet-stream", "abc".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> service.upload(file))
                .isInstanceOf(ClientException.class)
                .hasMessageContaining(".md");
    }

    @Test
    void shouldDeleteVectorsBeforeDeletingDbRecord() {
        when(kbDocumentMapper.selectById(9001L)).thenReturn(KbDocumentDO.builder()
                .id(9001L).docName("rules.md").build());

        service.deleteDocument(9001L);

        verify(vectorStore).deleteByDocId(9001L);
        verify(kbDocumentMapper).deleteById(9001L);
    }
}
