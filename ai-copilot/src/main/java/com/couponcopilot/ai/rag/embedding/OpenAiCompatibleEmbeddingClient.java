package com.couponcopilot.ai.rag.embedding;

import com.couponcopilot.ai.config.AiEmbeddingProperties;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.common.exception.RemoteException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * OpenAI 兼容协议 Embedding 客户端：同时支持本地 Ollama（/v1/embeddings）与云端模型服务。
 */
@Slf4j
@Component
public class OpenAiCompatibleEmbeddingClient implements EmbeddingClient {

    private static final MediaType JSON_MEDIA_TYPE = MediaType.get("application/json; charset=utf-8");

    private final AiEmbeddingProperties properties;
    private final ObjectMapper objectMapper;
    private final OkHttpClient httpClient;

    public OpenAiCompatibleEmbeddingClient(AiEmbeddingProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        int timeout = Math.max(5, properties.getTimeoutSeconds());
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(timeout, TimeUnit.SECONDS)
                .writeTimeout(timeout, TimeUnit.SECONDS)
                .build();
    }

    @Override
    public List<float[]> embedBatch(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        if (!properties.isConfigured()) {
            throw new RemoteException("Embedding 服务未配置，请检查 AI_EMBEDDING_BASE_URL 与 AI_EMBEDDING_MODEL",
                    AiErrorCode.AI_EMBEDDING_ERROR);
        }

        int batchSize = Math.max(1, properties.getBatchSize());
        List<float[]> allVectors = new ArrayList<>(texts.size());
        for (int start = 0; start < texts.size(); start += batchSize) {
            int end = Math.min(texts.size(), start + batchSize);
            List<String> subList = texts.subList(start, end);
            allVectors.addAll(requestSingleBatch(subList));
        }
        return allVectors;
    }

    private List<float[]> requestSingleBatch(List<String> batch) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", properties.getModel());
        payload.put("input", batch);

        String url = properties.resolveEmbeddingsUrl();
        try {
            String bodyJson = objectMapper.writeValueAsString(payload);
            Request.Builder reqBuilder = new Request.Builder()
                    .url(url)
                    .post(RequestBody.create(bodyJson, JSON_MEDIA_TYPE))
                    .header("Content-Type", "application/json");
            if (StringUtils.hasText(properties.getApiKey())) {
                reqBuilder.header("Authorization", "Bearer " + properties.getApiKey().trim());
            }

            try (Response response = httpClient.newCall(reqBuilder.build()).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    log.warn("Embedding request failed: status={}, url={}, body={}",
                            response.code(), url, truncate(respBody));
                    throw new RemoteException("Embedding 服务返回异常状态码: " + response.code(),
                            AiErrorCode.AI_EMBEDDING_ERROR);
                }
                return parseEmbeddingsResponse(respBody, batch.size());
            }
        } catch (RemoteException ex) {
            throw ex;
        } catch (IOException ex) {
            log.error("Embedding HTTP call failed: url={}", url, ex);
            throw new RemoteException("调用 Embedding 服务失败: " + ex.getMessage(),
                    AiErrorCode.AI_EMBEDDING_ERROR);
        }
    }

    private List<float[]> parseEmbeddingsResponse(String respBody, int expectedSize) throws IOException {
        JsonNode root = objectMapper.readTree(respBody);
        JsonNode dataNode = root.path("data");
        if (!dataNode.isArray() || dataNode.size() != expectedSize) {
            throw new RemoteException("Embedding 返回向量数量与输入不匹配，期望=" + expectedSize + "，实际=" + dataNode.size(),
                    AiErrorCode.AI_EMBEDDING_ERROR);
        }

        float[][] ordered = new float[expectedSize][];
        for (int i = 0; i < dataNode.size(); i++) {
            JsonNode item = dataNode.get(i);
            int idx = item.has("index") ? item.get("index").asInt(i) : i;
            if (idx < 0 || idx >= expectedSize) {
                idx = i;
            }
            JsonNode vecNode = item.path("embedding");
            if (!vecNode.isArray() || vecNode.isEmpty()) {
                throw new RemoteException("Embedding 返回了空向量", AiErrorCode.AI_EMBEDDING_ERROR);
            }
            float[] vector = new float[vecNode.size()];
            for (int j = 0; j < vecNode.size(); j++) {
                vector[j] = (float) vecNode.get(j).asDouble();
            }
            ordered[idx] = vector;
        }

        List<float[]> result = new ArrayList<>(expectedSize);
        for (float[] vec : ordered) {
            if (vec == null) {
                throw new RemoteException("Embedding 响应索引不完整", AiErrorCode.AI_EMBEDDING_ERROR);
            }
            result.add(vec);
        }
        return result;
    }

    private static String truncate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }
}
