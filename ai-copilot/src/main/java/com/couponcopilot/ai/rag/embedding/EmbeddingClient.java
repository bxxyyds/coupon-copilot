package com.couponcopilot.ai.rag.embedding;

import java.util.List;

/**
 * 文本向量化（Embedding）客户端抽象。
 */
public interface EmbeddingClient {

    /**
     * 批量将文本转换为向量数组，返回顺序与入参严格一致。
     */
    List<float[]> embedBatch(List<String> texts);

    /**
     * 单条文本向量化便捷方法。
     */
    default float[] embed(String text) {
        List<float[]> vectors = embedBatch(List.of(text));
        return vectors.isEmpty() ? new float[0] : vectors.get(0);
    }
}
