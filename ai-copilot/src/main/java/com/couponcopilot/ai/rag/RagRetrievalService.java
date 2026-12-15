package com.couponcopilot.ai.rag;

import com.couponcopilot.ai.config.AiRagProperties;
import com.couponcopilot.ai.dto.resp.CitationDTO;
import com.couponcopilot.ai.rag.embedding.EmbeddingClient;
import com.couponcopilot.ai.rag.vector.VectorSearchHit;
import com.couponcopilot.ai.rag.vector.VectorStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 向量检索与引用上下文拼装服务：
 * - 将问题向量化并在 Qdrant 召回 Top-K
 * - 按最低相似度阈值过滤噪音，并按最大字符预算截断，防止撑爆本地模型上下文窗口
 * - 向量库或 Embedding 临时不可用时优雅降级返回空结果，不阻断主对话
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RagRetrievalService {

    private final AiRagProperties ragProperties;
    private final EmbeddingClient embeddingClient;
    private final VectorStore vectorStore;

    public RagRetrievalResult retrieve(String query) {
        if (!ragProperties.isEnabled() || !StringUtils.hasText(query)) {
            return RagRetrievalResult.empty();
        }
        try {
            float[] queryVector = embeddingClient.embed(query.trim());
            if (queryVector == null || queryVector.length == 0) {
                return RagRetrievalResult.empty();
            }
            int topK = Math.max(1, ragProperties.getTopK());
            List<VectorSearchHit> rawHits = vectorStore.search(queryVector, topK);
            if (rawHits == null || rawHits.isEmpty()) {
                return RagRetrievalResult.empty();
            }
            return buildResult(rawHits);
        } catch (Exception ex) {
            log.warn("RAG retrieval degraded to empty result: reason={}", ex.getMessage());
            return RagRetrievalResult.empty();
        }
    }

    private RagRetrievalResult buildResult(List<VectorSearchHit> rawHits) {
        double minScore = ragProperties.getMinScore();
        int maxContextChars = Math.max(400, ragProperties.getMaxContextChars());
        int maxSnippetChars = Math.max(80, ragProperties.getMaxSnippetChars());

        List<CitationDTO> citations = new ArrayList<>();
        StringBuilder contextBuilder = new StringBuilder();
        int index = 1;

        for (VectorSearchHit hit : rawHits) {
            if (hit == null || !StringUtils.hasText(hit.getContent()) || hit.getScore() < minScore) {
                continue;
            }
            String block = formatContextBlock(index, hit);
            if (!citations.isEmpty() && contextBuilder.length() + block.length() > maxContextChars) {
                break;
            }
            if (!contextBuilder.isEmpty()) {
                contextBuilder.append("\n\n");
            }
            contextBuilder.append(block);

            citations.add(CitationDTO.builder()
                    .index(index)
                    .chunkId(hit.getChunkId())
                    .docId(hit.getDocId())
                    .docName(hit.getDocName())
                    .sectionTitle(hit.getSectionTitle())
                    .snippet(buildSnippet(hit.getContent(), maxSnippetChars))
                    .score(roundScore(hit.getScore()))
                    .build());
            index++;
        }
        return new RagRetrievalResult(citations, contextBuilder.toString());
    }

    private static String formatContextBlock(int index, VectorSearchHit hit) {
        return "[" + index + "] 来源：" + safe(hit.getDocName()) + " | 章节：" + safe(hit.getSectionTitle())
                + "\n" + hit.getContent().trim();
    }

    private static String buildSnippet(String content, int maxChars) {
        String compact = content.replaceAll("\\s+", " ").trim();
        if (compact.length() <= maxChars) {
            return compact;
        }
        return compact.substring(0, maxChars) + "...";
    }

    private static double roundScore(double score) {
        return Math.round(score * 10000.0) / 10000.0;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    public record RagRetrievalResult(List<CitationDTO> citations, String contextText) {

        public static RagRetrievalResult empty() {
            return new RagRetrievalResult(List.of(), "");
        }

        public boolean hasCitations() {
            return citations != null && !citations.isEmpty();
        }
    }
}
