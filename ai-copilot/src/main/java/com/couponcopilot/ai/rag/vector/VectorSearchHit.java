package com.couponcopilot.ai.rag.vector;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 向量检索单条命中结果（Step 22 检索与引用溯源直接使用）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VectorSearchHit {

    private String chunkId;

    private Long docId;

    private String docName;

    private String sectionTitle;

    private String content;

    private double score;
}
