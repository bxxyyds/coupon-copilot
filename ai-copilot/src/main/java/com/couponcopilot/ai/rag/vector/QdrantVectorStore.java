package com.couponcopilot.ai.rag.vector;

import com.couponcopilot.ai.config.QdrantProperties;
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

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 基于 Qdrant REST API（:6333）的向量存储实现，零重依赖、适配 16G 轻量开发机。
 */
@Slf4j
@Component
public class QdrantVectorStore implements VectorStore {

    private static final MediaType JSON_MEDIA_TYPE = MediaType.get("application/json; charset=utf-8");

    private final QdrantProperties properties;
    private final ObjectMapper objectMapper;
    private final OkHttpClient httpClient;

    public QdrantVectorStore(QdrantProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        int timeout = Math.max(5, properties.getTimeoutSeconds());
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(timeout, TimeUnit.SECONDS)
                .writeTimeout(timeout, TimeUnit.SECONDS)
                .build();
    }

    @Override
    public void ensureCollection(int vectorSize) {
        if (vectorSize <= 0) {
            throw new RemoteException("向量维度必须大于 0", AiErrorCode.AI_VECTOR_STORE_ERROR);
        }
        String collectionUrl = collectionUrl();
        Request checkReq = new Request.Builder().url(collectionUrl).get().build();
        try (Response checkResp = httpClient.newCall(checkReq).execute()) {
            if (checkResp.isSuccessful()) {
                return;
            }
            if (checkResp.code() != 404) {
                String body = checkResp.body() != null ? checkResp.body().string() : "";
                throw new RemoteException("检查 Qdrant 集合失败，HTTP=" + checkResp.code() + "，" + truncate(body),
                        AiErrorCode.AI_VECTOR_STORE_ERROR);
            }
        } catch (RemoteException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new RemoteException("连接 Qdrant 失败: " + ex.getMessage(),
                    AiErrorCode.AI_VECTOR_STORE_ERROR);
        }

        // 集合不存在时按实际维度创建 Cosine 向量集合
        Map<String, Object> vectorsConfig = Map.of("size", vectorSize, "distance", "Cosine");
        Map<String, Object> createPayload = Map.of("vectors", vectorsConfig);
        executeJsonRequest("PUT", collectionUrl, createPayload, "创建 Qdrant 集合");
        log.info("Created Qdrant collection '{}' with vectorSize={}", properties.getCollectionName(), vectorSize);
    }

    @Override
    public void upsert(List<VectorChunk> chunks) {
        if (chunks == null || chunks.isEmpty()) {
            return;
        }
        List<Map<String, Object>> points = new ArrayList<>(chunks.size());
        for (VectorChunk chunk : chunks) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("doc_id", chunk.getDocId());
            payload.put("doc_name", chunk.getDocName());
            payload.put("section_title", chunk.getSectionTitle());
            payload.put("content", chunk.getContent());

            Map<String, Object> point = new LinkedHashMap<>();
            point.put("id", chunk.getChunkId());
            point.put("vector", chunk.getVector());
            point.put("payload", payload);
            points.add(point);
        }

        String url = collectionUrl() + "/points?wait=true";
        executeJsonRequest("PUT", url, Map.of("points", points), "写入 Qdrant 向量点");
    }

    @Override
    public void deleteByDocId(Long docId) {
        if (docId == null) {
            return;
        }
        Map<String, Object> condition = Map.of(
                "key", "doc_id",
                "match", Map.of("value", docId)
        );
        Map<String, Object> body = Map.of(
                "filter", Map.of("must", List.of(condition))
        );
        String url = collectionUrl() + "/points/delete?wait=true";
        try {
            String json = objectMapper.writeValueAsString(body);
            Request request = new Request.Builder()
                    .url(url)
                    .post(RequestBody.create(json, JSON_MEDIA_TYPE))
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                // 集合尚未创建时删除视为幂等成功
                if (response.code() == 404) {
                    return;
                }
                if (!response.isSuccessful()) {
                    String respBody = response.body() != null ? response.body().string() : "";
                    throw new RemoteException("按 docId 删除 Qdrant 向量失败，HTTP=" + response.code() + "，" + truncate(respBody),
                            AiErrorCode.AI_VECTOR_STORE_ERROR);
                }
            }
        } catch (RemoteException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new RemoteException("删除 Qdrant 向量网络异常: " + ex.getMessage(),
                    AiErrorCode.AI_VECTOR_STORE_ERROR);
        }
    }

    @Override
    public List<VectorSearchHit> search(float[] queryVector, int topK) {
        if (queryVector == null || queryVector.length == 0 || topK <= 0) {
            return List.of();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("vector", queryVector);
        body.put("limit", topK);
        body.put("with_payload", true);

        String url = collectionUrl() + "/points/search";
        String respBody = executeJsonRequest("POST", url, body, "检索 Qdrant 向量");
        try {
            JsonNode resultNode = objectMapper.readTree(respBody).path("result");
            if (!resultNode.isArray()) {
                return List.of();
            }
            List<VectorSearchHit> hits = new ArrayList<>(resultNode.size());
            for (JsonNode item : resultNode) {
                JsonNode payload = item.path("payload");
                hits.add(VectorSearchHit.builder()
                        .chunkId(item.path("id").asText(""))
                        .docId(payload.path("doc_id").isNumber() ? payload.path("doc_id").asLong() : null)
                        .docName(payload.path("doc_name").asText(""))
                        .sectionTitle(payload.path("section_title").asText(""))
                        .content(payload.path("content").asText(""))
                        .score(item.path("score").asDouble(0.0))
                        .build());
            }
            return hits;
        } catch (IOException ex) {
            throw new RemoteException("解析 Qdrant 检索响应失败: " + ex.getMessage(),
                    AiErrorCode.AI_VECTOR_STORE_ERROR);
        }
    }

    private String executeJsonRequest(String method, String url, Object payload, String actionDesc) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            RequestBody requestBody = RequestBody.create(json, JSON_MEDIA_TYPE);
            Request.Builder builder = new Request.Builder().url(url);
            if ("PUT".equalsIgnoreCase(method)) {
                builder.put(requestBody);
            } else {
                builder.post(requestBody);
            }
            try (Response response = httpClient.newCall(builder.build()).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    log.warn("{} failed: status={}, url={}, body={}",
                            actionDesc, response.code(), url, truncate(respBody));
                    throw new RemoteException(actionDesc + "失败，HTTP=" + response.code(),
                            AiErrorCode.AI_VECTOR_STORE_ERROR);
                }
                return respBody;
            }
        } catch (RemoteException ex) {
            throw ex;
        } catch (IOException ex) {
            log.error("{} IO error: url={}", actionDesc, url, ex);
            throw new RemoteException(actionDesc + "网络异常: " + ex.getMessage(),
                    AiErrorCode.AI_VECTOR_STORE_ERROR);
        }
    }

    private String collectionUrl() {
        return properties.normalizedBaseUrl() + "/collections/" + properties.getCollectionName();
    }

    private static String truncate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }
}
