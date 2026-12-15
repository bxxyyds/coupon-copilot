package com.couponcopilot.ai.rag.vector;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 写入向量数据库的单条知识片段实体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VectorChunk {

    private String chunkId;

    private Long docId;

    private String docName;

    private String sectionTitle;

    private String content;

    private float[] vector;
}
