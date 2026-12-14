package com.couponcopilot.ai.dto.resp;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 高危写操作人工确认 / 拒绝接口返回体。
 */
@Data
@Builder
public class AiActionConfirmResp {

    private String actionId;

    private String toolName;

    private String status;

    private String summaryText;

    private JsonNode result;

    private boolean duplicate;

    private LocalDateTime expireTime;
}
