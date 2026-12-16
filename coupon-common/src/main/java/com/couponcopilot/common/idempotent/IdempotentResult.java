package com.couponcopilot.common.idempotent;

import com.fasterxml.jackson.databind.JsonNode;

/** 只缓存成功响应的业务数据，重放时使用当前请求的 traceId。 */
public record IdempotentResult(String requestHash, JsonNode data) {
}
