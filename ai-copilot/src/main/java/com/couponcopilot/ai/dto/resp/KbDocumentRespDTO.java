package com.couponcopilot.ai.dto.resp;

import com.couponcopilot.ai.dao.entity.KbDocumentDO;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 知识库文档响应 DTO（雪花 ID 按字符串序列化，避免前端 JS 精度丢失）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KbDocumentRespDTO {

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String docName;

    private String docType;

    private Integer chunkCount;

    private String contentHash;

    private Integer status;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    public static KbDocumentRespDTO from(KbDocumentDO entity) {
        return KbDocumentRespDTO.builder()
                .id(entity.getId())
                .docName(entity.getDocName())
                .docType(entity.getDocType())
                .chunkCount(entity.getChunkCount())
                .contentHash(entity.getContentHash())
                .status(entity.getStatus())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }
}
