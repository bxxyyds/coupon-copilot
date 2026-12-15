package com.couponcopilot.ai.rag.chunk;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 文档切块结果：携带所属章节标题与纯文本内容，供向量化与引用溯源使用。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocumentChunk {

    private String chunkId;

    private String sectionTitle;

    private String content;
}
