package com.couponcopilot.ai.dao.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 知识库文档管理表实体（t_kb_document），通过 content_hash（SHA-256）保证幂等去重。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("t_kb_document")
public class KbDocumentDO {

    public static final int STATUS_PROCESSING = 0;
    public static final int STATUS_READY = 1;
    public static final int STATUS_FAILED = 2;

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String docName;

    private String docType;

    private Integer chunkCount;

    private String contentHash;

    private Integer status;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
