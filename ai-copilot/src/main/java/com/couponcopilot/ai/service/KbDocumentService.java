package com.couponcopilot.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.couponcopilot.ai.dao.entity.KbDocumentDO;
import com.couponcopilot.ai.dao.mapper.KbDocumentMapper;
import com.couponcopilot.ai.dto.resp.KbDocumentRespDTO;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.ai.rag.chunk.DocumentChunk;
import com.couponcopilot.ai.rag.chunk.MarkdownChunker;
import com.couponcopilot.ai.rag.embedding.EmbeddingClient;
import com.couponcopilot.ai.rag.vector.VectorChunk;
import com.couponcopilot.ai.rag.vector.VectorStore;
import com.couponcopilot.common.errorcode.BaseErrorCode;
import com.couponcopilot.common.exception.ClientException;
import com.couponcopilot.common.exception.ServiceException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * 知识库文档入库与管理服务：
 * - SHA-256 摘要去重（已就绪文档拒绝重复入库，历史失败文档允许清理重试）
 * - 无大事务设计：Embedding HTTP 与 Qdrant 写入均在数据库事务外执行
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KbDocumentService {

    private static final long MAX_FILE_BYTES = 5L * 1024 * 1024;

    private final KbDocumentMapper kbDocumentMapper;
    private final MarkdownChunker markdownChunker;
    private final EmbeddingClient embeddingClient;
    private final VectorStore vectorStore;

    /**
     * 上传并向量化入库 Markdown / 文本知识文档。
     */
    public KbDocumentRespDTO upload(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ClientException("上传文件不能为空", BaseErrorCode.CLIENT_ERROR);
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new ClientException("单文件大小不能超过 5MB", BaseErrorCode.CLIENT_ERROR);
        }

        String originalName = StringUtils.hasText(file.getOriginalFilename())
                ? file.getOriginalFilename().trim()
                : "unnamed.md";
        String docType = resolveDocType(originalName);

        byte[] rawBytes;
        try {
            rawBytes = file.getBytes();
        } catch (IOException ex) {
            throw new ClientException("读取上传文件内容失败", BaseErrorCode.CLIENT_ERROR);
        }
        String content = new String(rawBytes, StandardCharsets.UTF_8);
        if (!StringUtils.hasText(content)) {
            throw new ClientException("文档内容不能为空白", BaseErrorCode.CLIENT_ERROR);
        }

        String contentHash = sha256Hex(rawBytes);
        KbDocumentDO doc = prepareDocumentRecord(originalName, docType, contentHash);

        try {
            List<DocumentChunk> chunks = markdownChunker.chunk(originalName, content);
            if (chunks.isEmpty()) {
                throw new ClientException("未能从文档中解析出有效文本分块", BaseErrorCode.CLIENT_ERROR);
            }

            List<String> texts = chunks.stream().map(DocumentChunk::getContent).toList();
            List<float[]> vectors = embeddingClient.embedBatch(texts);
            int vectorDim = vectors.get(0).length;

            vectorStore.ensureCollection(vectorDim);

            List<VectorChunk> vectorChunks = new ArrayList<>(chunks.size());
            for (int i = 0; i < chunks.size(); i++) {
                DocumentChunk c = chunks.get(i);
                vectorChunks.add(VectorChunk.builder()
                        .chunkId(c.getChunkId())
                        .docId(doc.getId())
                        .docName(doc.getDocName())
                        .sectionTitle(c.getSectionTitle())
                        .content(c.getContent())
                        .vector(vectors.get(i))
                        .build());
            }
            vectorStore.upsert(vectorChunks);

            doc.setChunkCount(vectorChunks.size());
            doc.setStatus(KbDocumentDO.STATUS_READY);
            doc.setUpdateTime(LocalDateTime.now());
            kbDocumentMapper.updateById(doc);

            log.info("KB document ingested successfully: docId={}, docName={}, chunks={}, dim={}",
                    doc.getId(), doc.getDocName(), vectorChunks.size(), vectorDim);
            return KbDocumentRespDTO.from(doc);
        } catch (RuntimeException ex) {
            markFailedAndCleanup(doc, ex);
            throw ex;
        }
    }

    /**
     * 查询全部知识库文档（按创建时间倒序）。
     */
    public List<KbDocumentRespDTO> listDocuments() {
        List<KbDocumentDO> list = kbDocumentMapper.selectList(
                new LambdaQueryWrapper<KbDocumentDO>().orderByDesc(KbDocumentDO::getCreateTime));
        return list.stream().map(KbDocumentRespDTO::from).toList();
    }

    /**
     * 删除知识库文档：先删 Qdrant 向量，再删 MySQL 元数据，避免留下幽灵向量。
     */
    public void deleteDocument(Long docId) {
        if (docId == null) {
            throw new ClientException("docId 不能为空", BaseErrorCode.CLIENT_ERROR);
        }
        KbDocumentDO existing = kbDocumentMapper.selectById(docId);
        if (existing == null) {
            throw new ServiceException(AiErrorCode.KB_DOCUMENT_NOT_FOUND);
        }
        vectorStore.deleteByDocId(docId);
        kbDocumentMapper.deleteById(docId);
        log.info("KB document deleted: docId={}, docName={}", docId, existing.getDocName());
    }

    private KbDocumentDO prepareDocumentRecord(String docName, String docType, String contentHash) {
        KbDocumentDO existing = kbDocumentMapper.selectOne(
                new LambdaQueryWrapper<KbDocumentDO>().eq(KbDocumentDO::getContentHash, contentHash));
        if (existing != null) {
            if (Integer.valueOf(KbDocumentDO.STATUS_READY).equals(existing.getStatus())) {
                throw new ServiceException(
                        "文档内容与已入库文档《" + existing.getDocName() + "》完全相同，已跳过重复入库",
                        AiErrorCode.KB_DOCUMENT_DUPLICATE);
            }
            if (Integer.valueOf(KbDocumentDO.STATUS_PROCESSING).equals(existing.getStatus())) {
                throw new ServiceException(AiErrorCode.KB_DOCUMENT_PROCESSING);
            }
            // 上次入库失败的记录允许重试：先清理可能残留的向量再复用记录
            safeDeleteVectors(existing.getId());
            existing.setDocName(docName);
            existing.setDocType(docType);
            existing.setChunkCount(0);
            existing.setStatus(KbDocumentDO.STATUS_PROCESSING);
            existing.setUpdateTime(LocalDateTime.now());
            kbDocumentMapper.updateById(existing);
            return existing;
        }

        LocalDateTime now = LocalDateTime.now();
        KbDocumentDO record = KbDocumentDO.builder()
                .docName(docName)
                .docType(docType)
                .chunkCount(0)
                .contentHash(contentHash)
                .status(KbDocumentDO.STATUS_PROCESSING)
                .createTime(now)
                .updateTime(now)
                .build();
        try {
            kbDocumentMapper.insert(record);
            return record;
        } catch (DuplicateKeyException ex) {
            throw new ServiceException(AiErrorCode.KB_DOCUMENT_DUPLICATE);
        }
    }

    private void markFailedAndCleanup(KbDocumentDO doc, RuntimeException cause) {
        log.warn("KB ingestion failed for docId={}, docName={}, reason={}",
                doc.getId(), doc.getDocName(), cause.getMessage());
        safeDeleteVectors(doc.getId());
        try {
            doc.setStatus(KbDocumentDO.STATUS_FAILED);
            doc.setChunkCount(0);
            doc.setUpdateTime(LocalDateTime.now());
            kbDocumentMapper.updateById(doc);
        } catch (Exception updateEx) {
            log.error("Failed to mark KB document FAILED: docId={}", doc.getId(), updateEx);
        }
    }

    private void safeDeleteVectors(Long docId) {
        try {
            vectorStore.deleteByDocId(docId);
        } catch (Exception ex) {
            log.warn("Best-effort cleanup of Qdrant vectors failed for docId={}: {}", docId, ex.getMessage());
        }
    }

    private static String resolveDocType(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".md") || lower.endsWith(".markdown")) {
            return "markdown";
        }
        if (lower.endsWith(".txt")) {
            return "text";
        }
        throw new ClientException("暂仅支持上传 .md / .markdown / .txt 格式知识文档", BaseErrorCode.CLIENT_ERROR);
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
