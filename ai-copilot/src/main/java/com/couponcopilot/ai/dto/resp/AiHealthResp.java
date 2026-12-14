package com.couponcopilot.ai.dto.resp;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI 服务健康检查响应。
 */
@Data
@Builder
public class AiHealthResp {

    private String service;

    private String status;

    private String model;

    private boolean configured;

    private LocalDateTime serverTime;
}
