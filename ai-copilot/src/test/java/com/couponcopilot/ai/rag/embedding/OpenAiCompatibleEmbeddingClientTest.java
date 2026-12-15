package com.couponcopilot.ai.rag.embedding;

import com.couponcopilot.ai.config.AiEmbeddingProperties;
import com.couponcopilot.common.exception.RemoteException;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenAiCompatibleEmbeddingClientTest {

    private MockWebServer server;
    private OpenAiCompatibleEmbeddingClient client;

    @BeforeEach
    void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
        AiEmbeddingProperties props = new AiEmbeddingProperties();
        props.setBaseUrl(server.url("/v1").toString());
        props.setApiKey("test-key");
        props.setModel("bge-m3");
        props.setBatchSize(2);
        client = new OpenAiCompatibleEmbeddingClient(props, new ObjectMapper());
    }

    @AfterEach
    void tearDown() throws Exception {
        server.shutdown();
    }

    @Test
    void shouldEmbedInBatchesAndPreserveOrderByIndex() {
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("""
                        {"data":[
                          {"index":1,"embedding":[0.3,0.4]},
                          {"index":0,"embedding":[0.1,0.2]}
                        ]}"""));
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("""
                        {"data":[
                          {"index":0,"embedding":[0.5,0.6]}
                        ]}"""));

        List<float[]> vectors = client.embedBatch(List.of("first", "second", "third"));

        assertThat(vectors).hasSize(3);
        assertThat(vectors.get(0)).containsExactly(0.1f, 0.2f);
        assertThat(vectors.get(1)).containsExactly(0.3f, 0.4f);
        assertThat(vectors.get(2)).containsExactly(0.5f, 0.6f);
        assertThat(server.getRequestCount()).isEqualTo(2);
    }

    @Test
    void shouldThrowRemoteExceptionWhenUpstreamReturnsError() {
        server.enqueue(new MockResponse().setResponseCode(500).setBody("internal error"));

        assertThatThrownBy(() -> client.embed("test"))
                .isInstanceOf(RemoteException.class)
                .hasMessageContaining("500");
    }
}
