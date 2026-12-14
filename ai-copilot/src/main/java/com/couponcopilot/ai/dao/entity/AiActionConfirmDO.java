package com.couponcopilot.ai.dao.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * AI 高危写操作人工确认实体（对应表 t_ai_action_confirm）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("t_ai_action_confirm")
public class AiActionConfirmDO {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_EXECUTING = "EXECUTING";
    public static final String STATUS_EXECUTED = "EXECUTED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_EXPIRED = "EXPIRED";

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String sessionId;

    private Long userId;

    private Long shopId;

    private String roleType;

    private String toolName;

    private String argumentsJson;

    private String summaryText;

    private String idempotentKey;

    private String status;

    private String resultJson;

    private LocalDateTime expireTime;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
