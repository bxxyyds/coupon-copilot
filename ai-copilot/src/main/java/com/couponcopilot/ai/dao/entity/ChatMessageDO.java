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
 * AI 对话历史消息实体（对应表 t_chat_message）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("t_chat_message")
public class ChatMessageDO {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String sessionId;

    private String role;

    private String content;

    private String citationsJson;

    private String toolCallsJson;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
