package com.couponcopilot.ai.dto.resp;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 会话列表项响应。
 */
@Data
@Builder
public class ChatSessionResp {

    private String sessionId;

    private String roleType;

    private String title;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
