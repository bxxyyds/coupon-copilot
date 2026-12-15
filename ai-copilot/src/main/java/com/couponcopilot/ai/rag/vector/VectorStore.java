package com.couponcopilot.ai.rag.vector;

import java.util.List;

/**
 * 向量存储策略接口：当前默认实现为轻量单容器 Qdrant，后续可无缝切换 Milvus 等引擎。
 */
public interface VectorStore {

    /**
     * 确保目标 Collection 已存在，不存在时按传入向量维度自动创建（Cosine 距离）。
     */
    void ensureCollection(int vectorSize);

    /**
     * 批量写入或更新知识片段向量。
     */
    void upsert(List<VectorChunk> chunks);

    /**
     * 按文档 ID 删除该文档下的所有向量点。
     */
    void deleteByDocId(Long docId);

    /**
     * 按查询向量召回最相似的 Top-K 片段（Step 22 启用）。
     */
    List<VectorSearchHit> search(float[] queryVector, int topK);
}
