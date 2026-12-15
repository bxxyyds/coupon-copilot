package com.couponcopilot.ai.rag;

import com.couponcopilot.ai.config.AiRagProperties;
import com.couponcopilot.ai.rag.embedding.EmbeddingClient;
import com.couponcopilot.ai.rag.vector.VectorSearchHit;
import com.couponcopilot.ai.rag.vector.VectorStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RagRetrievalServiceTest {

    @Mock
    private EmbeddingClient embeddingClient;

    @Mock
    private VectorStore vectorStore;

    private AiRagProperties properties;
    private RagRetrievalService service;

    @BeforeEach
    void setUp() {
        properties = new AiRagProperties();
        properties.setTopK(5);
        properties.setMinScore(0.4);
        properties.setMaxContextChars(500);
        service = new RagRetrievalService(properties, embeddingClient, vectorStore);
    }

    @Test
    void shouldFilterLowScoreHitsAndFormatIndexedCitations() {
        when(embeddingClient.embed("满减券能叠加吗")).thenReturn(new float[]{0.1f, 0.2f});
        when(vectorStore.search(any(), eq(5))).thenReturn(List.of(
                VectorSearchHit.builder()
                        .chunkId("c1").docId(1L).docName("01-rules.md")
                        .sectionTitle("3.1 同订单不可叠加原则").content("同笔订单最多核销1张券，互不叠加。")
                        .score(0.86123).build(),
                VectorSearchHit.builder()
                        .chunkId("c2").docId(2L).docName("02-other.md")
                        .sectionTitle("无关章节").content("无关内容")
                        .score(0.21).build()
        ));

        RagRetrievalService.RagRetrievalResult result = service.retrieve("满减券能叠加吗");

        assertThat(result.hasCitations()).isTrue();
        assertThat(result.citations()).hasSize(1);
        assertThat(result.citations().get(0).getIndex()).isEqualTo(1);
        assertThat(result.citations().get(0).getDocName()).isEqualTo("01-rules.md");
        assertThat(result.citations().get(0).getScore()).isEqualTo(0.8612);
        assertThat(result.contextText()).contains("[1] 来源：01-rules.md", "互不叠加");
    }

    @Test
    void shouldDegradeGracefullyWhenVectorStoreThrows() {
        when(embeddingClient.embed("B000201")).thenThrow(new RuntimeException("connection refused"));

        RagRetrievalService.RagRetrievalResult result = service.retrieve("B000201");

        assertThat(result.hasCitations()).isFalse();
        assertThat(result.contextText()).isEmpty();
    }
}
