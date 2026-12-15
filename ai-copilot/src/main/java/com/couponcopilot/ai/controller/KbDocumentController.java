package com.couponcopilot.ai.controller;

import com.couponcopilot.ai.dto.resp.KbDocumentRespDTO;
import com.couponcopilot.ai.service.KbDocumentService;
import com.couponcopilot.common.result.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 知识库文档管理接口（上传分块入库、列表查询、级联删除）。
 */
@Tag(name = "AI 知识库管理", description = "Markdown 知识文档向量化入库、去重与删除")
@RestController
@RequestMapping("/api/ai/kb")
@RequiredArgsConstructor
public class KbDocumentController {

    private final KbDocumentService kbDocumentService;

    @Operation(summary = "上传知识库文档（支持 .md / .txt，SHA-256 去重）")
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<KbDocumentRespDTO> upload(@RequestParam("file") MultipartFile file) {
        return Result.success(kbDocumentService.upload(file));
    }

    @Operation(summary = "查询知识库文档列表")
    @GetMapping("/list")
    public Result<List<KbDocumentRespDTO>> list() {
        return Result.success(kbDocumentService.listDocuments());
    }

    @Operation(summary = "删除知识库文档并级联清理 Qdrant 向量")
    @DeleteMapping("/{docId}")
    public Result<Void> delete(@PathVariable("docId") Long docId) {
        kbDocumentService.deleteDocument(docId);
        return Result.success();
    }
}
