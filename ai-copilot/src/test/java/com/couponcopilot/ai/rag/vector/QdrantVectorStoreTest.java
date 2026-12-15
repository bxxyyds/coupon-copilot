package com.couponcopilot.ai.rag.vector;

import com.couponcopilot.ai.config.QdrantProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class QdrantVectorStoreTest {

    private MockWebServer server;
    private QdrantVectorStore vectorStore;

    @BeforeEach
    void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
        QdrantProperties props = new QdrantProperties();
        props.setBaseUrl(server.url("").toString());
        props.setCollectionName("kb_chunk_vec");
        vectorStore = new QdrantVectorStore(props, new ObjectMapper());
    }

    @AfterEach
    void tearDown() throws Exception {
        server.shutdown();
    }

    @Test
    void shouldCreateCollectionWhenNotFound() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(404).setBody("{\"status\":\"error\"}"));
        server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"result\":true,\"status\":\"ok\"}"));

        vectorStore.ensureCollection(1024);

        RecordedRequest checkReq = server.takeRequest();
        assertThat(checkReq.getMethod()).isEqualTo("GET");
        assertThat(checkReq.getPath()).isEqualTo("/collections/kb_chunk_vec");

        RecordedRequest createReq = server.takeRequest();
        assertThat(createReq.getMethod()).isEqualTo("PUT");
        assertThat(createReq.getBody().readUtf8()).contains("\"size\":1024", "\"distance\":\"Cosine\"");
    }

    @Test
    void shouldUpsertDeleteAndSearchPoints() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"result\":{\"status\":\"completed\"}}"));
        server.enqueue(new MockResponse().setResponseCode(200).setBody("""
                {"result":[
                  {"id":"c1","score":0.92,"payload":{"doc_id":1001,"doc_name":"01.md","section_title":"叠加","content":"不可叠加"}}
                ]}"""));
        server.enqueue(new MockResponse().setResponseCode(200).setBody("{\"result\":{\"status\":\"completed\"}}"));

        vectorStore.upsert(List.of(VectorChunk.builder()
                .chunkId("c1")
                .docId(1001L)
                .docName("01.md")
                .sectionTitle("叠加")
                .content("不可叠加")
                .vector(new float[]{0.1f, 0.2f})
                .build()));

        List<VectorSearchHit> hits = vectorStore.search(new float[]{0.1f, 0.2f}, 5);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).getDocId()).isEqualTo(1001L);
        assertThat(hits.get(0).getSectionTitle()).isEqualTo("叠加");
        assertThat(hits.get(0).getScore()).isEqualTo(0.92);

        vectorStore.deleteByDocId(1001L);

        RecordedRequest upsertReq = server.takeRequest();
        assertThat(upsertReq.getMethod()).isEqualTo("PUT");
        assertThat(upsertReq.getPath()).isEqualTo("/collections/kb_chunk_vec/points?wait=true");

        RecordedRequest searchReq = server.takeRequest();
        assertThat(searchReq.getPath()).isEqualTo("/collections/kb_chunk_vec/points/search");

        RecordedRequest deleteReq = server.takeRequest();
        assertThat(deleteReq.getPath()).isEqualTo("/collections/kb_chunk_vec/points/delete?wait=true");
        assertThat(deleteReq.getBody().readUtf8()).contains("\"doc_id\"", "1001");
    }
}
