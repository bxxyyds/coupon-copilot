package com.couponcopilot.ai.llm;

import com.couponcopilot.ai.config.AiModelProperties;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAiCompatibleLlmClientTest {

    private MockWebServer mockWebServer;
    private OkHttpClient okHttpClient;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() throws Exception {
        mockWebServer = new MockWebServer();
        mockWebServer.start();
        okHttpClient = new OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build();
        objectMapper = new ObjectMapper();
    }

    @AfterEach
    void tearDown() throws Exception {
        okHttpClient.dispatcher().executorService().shutdownNow();
        okHttpClient.connectionPool().evictAll();
        mockWebServer.shutdown();
    }

    @Test
    void shouldStreamDeltasAndCompleteOnDoneMarker() throws Exception {
        String sseBody = ""
                + "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"内部思考\"}}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{\"content\":\"你好，\"}}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{\"content\":\"我是卡券助手\"}}]}\n\n"
                + "data: {\"choices\":[],\"usage\":{\"total_tokens\":12}}\n\n"
                + "data: [DONE]\n\n";

        mockWebServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sseBody));

        AiModelProperties props = createProperties(mockWebServer.url("/v1").toString(), "test-key", "qwen3.5:9b");
        OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(okHttpClient, props, objectMapper);

        List<String> deltas = new CopyOnWriteArrayList<>();
        AtomicInteger completeCount = new AtomicInteger();
        AtomicReference<String> errorRef = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);

        client.streamChat(
                LlmStreamRequest.builder()
                        .messages(List.of(ChatMessage.system("sys"), ChatMessage.user("hi")))
                        .temperature(0.5)
                        .maxTokens(256)
                        .build(),
                new LlmStreamHandler() {
                    @Override
                    public void onDelta(String content) {
                        deltas.add(content);
                    }

                    @Override
                    public void onComplete() {
                        completeCount.incrementAndGet();
                        latch.countDown();
                    }

                    @Override
                    public void onError(String errorCode, String errorMessage) {
                        errorRef.set(errorCode + ":" + errorMessage);
                        latch.countDown();
                    }
                });

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertEquals(List.of("你好，", "我是卡券助手"), deltas);
        assertEquals(1, completeCount.get());
        assertEquals(null, errorRef.get());

        RecordedRequest recorded = mockWebServer.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("/v1/chat/completions", recorded.getPath());
        assertEquals("Bearer test-key", recorded.getHeader("Authorization"));
        JsonNode reqJson = objectMapper.readTree(recorded.getBody().readUtf8());
        assertEquals("qwen3.5:9b", reqJson.get("model").asText());
        assertTrue(reqJson.get("stream").asBoolean());
        assertEquals(256, reqJson.get("max_tokens").asInt());
    }

    @Test
    void shouldCompleteWhenServerClosesWithoutDoneMarker() throws Exception {
        String sseBody = "data: {\"choices\":[{\"delta\":{\"content\":\"完成\"}}]}\n\n";
        mockWebServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sseBody));

        AiModelProperties props = createProperties(mockWebServer.url("/v1/chat/completions").toString(), "k", "deepseek-chat");
        OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(okHttpClient, props, objectMapper);

        List<String> deltas = new CopyOnWriteArrayList<>();
        AtomicInteger completeCount = new AtomicInteger();
        CountDownLatch latch = new CountDownLatch(1);

        client.streamChat(
                LlmStreamRequest.builder().messages(List.of(ChatMessage.user("hi"))).build(),
                new LlmStreamHandler() {
                    @Override
                    public void onDelta(String content) {
                        deltas.add(content);
                    }

                    @Override
                    public void onComplete() {
                        completeCount.incrementAndGet();
                        latch.countDown();
                    }

                    @Override
                    public void onError(String errorCode, String errorMessage) {
                        latch.countDown();
                    }
                });

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertEquals(List.of("完成"), deltas);
        assertEquals(1, completeCount.get());
    }

    @Test
    void shouldFailImmediatelyWhenApiKeyMissing() {
        AiModelProperties props = createProperties(mockWebServer.url("/v1").toString(), "", "deepseek-chat");
        OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(okHttpClient, props, objectMapper);

        AtomicReference<String> codeRef = new AtomicReference<>();
        client.streamChat(
                LlmStreamRequest.builder().messages(List.of(ChatMessage.user("hi"))).build(),
                new LlmStreamHandler() {
                    @Override
                    public void onDelta(String content) {
                    }

                    @Override
                    public void onComplete() {
                    }

                    @Override
                    public void onError(String errorCode, String errorMessage) {
                        codeRef.set(errorCode);
                    }
                });

        assertEquals(AiErrorCode.AI_CONFIG_MISSING.code(), codeRef.get());
        assertEquals(0, mockWebServer.getRequestCount());
    }

    @Test
    void shouldMapHttpErrorCodesProperly() throws Exception {
        assertHttpErrorMapped(401, AiErrorCode.AI_AUTH_FAILED.code());
        assertHttpErrorMapped(429, AiErrorCode.AI_RATE_LIMITED.code());
        assertHttpErrorMapped(500, AiErrorCode.AI_MODEL_CALL_ERROR.code());
    }

    @Test
    void shouldResolveChatCompletionsUrlVariants() {
        AiModelProperties props = new AiModelProperties();
        props.setBaseUrl("https://api.deepseek.com/v1/");
        assertEquals("https://api.deepseek.com/v1/chat/completions", props.resolveChatCompletionsUrl());

        props.setBaseUrl("http://127.0.0.1:11434/v1/chat/completions");
        assertEquals("http://127.0.0.1:11434/v1/chat/completions", props.resolveChatCompletionsUrl());

        props.setApiKey("   ");
        assertFalse(props.isConfigured());
    }

    @Test
    void shouldAssembleChunkedToolCallsAndSendToolsPayload() throws Exception {
        String sseBody = ""
                + "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\",\"tool_calls\":[{\"index\":0,\"id\":\"call_abc\",\"type\":\"function\",\"function\":{\"name\":\"list_merchant_templates\",\"arguments\":\"{\\\"max\"}}]}}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"Stock\\\":100}\"}}]}}]}\n\n"
                + "data: [DONE]\n\n";

        mockWebServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sseBody));

        AiModelProperties props = createProperties(mockWebServer.url("/v1").toString(), "test-key", "qwen3.5:9b");
        OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(okHttpClient, props, objectMapper);

        AtomicReference<List<ToolCall>> callsRef = new AtomicReference<>();
        AtomicInteger completeCount = new AtomicInteger();
        CountDownLatch latch = new CountDownLatch(1);

        List<Map<String, Object>> tools = List.of(Map.of(
                "type", "function",
                "function", Map.of("name", "list_merchant_templates", "description", "查券")
        ));

        client.streamChat(
                LlmStreamRequest.builder()
                        .messages(List.of(ChatMessage.user("我有哪些券快没库存了")))
                        .tools(tools)
                        .build(),
                new LlmStreamHandler() {
                    @Override
                    public void onDelta(String content) {
                    }

                    @Override
                    public void onToolCalls(List<ToolCall> toolCalls) {
                        callsRef.set(toolCalls);
                        latch.countDown();
                    }

                    @Override
                    public void onComplete() {
                        completeCount.incrementAndGet();
                        latch.countDown();
                    }

                    @Override
                    public void onError(String errorCode, String errorMessage) {
                        latch.countDown();
                    }
                });

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertEquals(0, completeCount.get());
        assertEquals(1, callsRef.get().size());
        ToolCall call = callsRef.get().get(0);
        assertEquals("call_abc", call.getId());
        assertEquals("list_merchant_templates", call.getFunction().getName());
        assertEquals("{\"maxStock\":100}", call.getFunction().getArguments());

        RecordedRequest recorded = mockWebServer.takeRequest(2, TimeUnit.SECONDS);
        JsonNode reqJson = objectMapper.readTree(recorded.getBody().readUtf8());
        assertEquals("auto", reqJson.get("tool_choice").asText());
        assertEquals(1, reqJson.get("tools").size());
    }

    private void assertHttpErrorMapped(int statusCode, String expectedErrorCode) throws Exception {
        mockWebServer.enqueue(new MockResponse().setResponseCode(statusCode).setBody("{\"error\":\"fail\"}"));
        AiModelProperties props = createProperties(mockWebServer.url("/v1").toString(), "test-key", "deepseek-chat");
        OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(okHttpClient, props, objectMapper);

        AtomicReference<String> codeRef = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        client.streamChat(
                LlmStreamRequest.builder().messages(List.of(ChatMessage.user("hi"))).build(),
                new LlmStreamHandler() {
                    @Override
                    public void onDelta(String content) {
                    }

                    @Override
                    public void onComplete() {
                        latch.countDown();
                    }

                    @Override
                    public void onError(String errorCode, String errorMessage) {
                        codeRef.set(errorCode);
                        latch.countDown();
                    }
                });

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertEquals(expectedErrorCode, codeRef.get());
    }

    private static AiModelProperties createProperties(String baseUrl, String apiKey, String model) {
        AiModelProperties props = new AiModelProperties();
        props.setBaseUrl(baseUrl);
        props.setApiKey(apiKey);
        props.setModel(model);
        return props;
    }
}
