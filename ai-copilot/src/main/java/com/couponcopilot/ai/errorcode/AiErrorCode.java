package com.couponcopilot.ai.errorcode;

import com.couponcopilot.common.errorcode.IErrorCode;

/**
 * AI 服务域三级错误码枚举：B 业务/并发繁忙，C 大模型配置与调用异常。
 */
public enum AiErrorCode implements IErrorCode {

    // ========== A: AI 请求与权限校验 ==========
    AI_IDENTITY_INCOMPLETE("A000401", "缺少必要的身份请求头信息"),
    AI_TOOL_FORBIDDEN("A000403", "当前角色无权调用该工具"),
    AI_ACTION_FORBIDDEN("A000405", "无权操作该确认单"),
    AI_SESSION_FORBIDDEN("A000406", "无权访问该对话会话"),

    // ========== B: AI 服务容量与业务状态 ==========
    AI_BUSY("B000401", "当前 AI 对话请求过多，请稍后再试"),
    AI_MAX_ITERATIONS_EXCEEDED("B000402", "工具调用轮次超过上限，已自动中止"),
    AI_ACTION_NOT_FOUND("B000403", "人工确认记录不存在"),
    AI_ACTION_EXPIRED("B000404", "该确认卡片已过期，请重新向 AI 发起操作"),
    AI_ACTION_STATE_INVALID("B000405", "当前确认单状态不允许此操作"),
    AI_ACTION_EXECUTING("B000406", "该确认单正在执行中，请勿重复点击"),
    AI_SESSION_NOT_FOUND("B000407", "对话会话不存在"),
    AI_TRACE_NOT_FOUND("B000408", "对话追踪记录不存在"),
    KB_DOCUMENT_DUPLICATE("B000501", "相同内容的知识库文档已存在，无需重复上传"),
    KB_DOCUMENT_NOT_FOUND("B000502", "知识库文档不存在"),
    KB_DOCUMENT_PROCESSING("B000503", "该知识库文档正在处理中，请稍后再试"),

    // ========== C: 下游大模型服务异常 ==========
    AI_CONFIG_MISSING("C000101", "大模型服务未配置，请先设置 AI_PRIMARY_BASE_URL / AI_PRIMARY_API_KEY / AI_PRIMARY_MODEL"),
    AI_AUTH_FAILED("C000102", "大模型鉴权失败，请检查 API Key 是否有效"),
    AI_RATE_LIMITED("C000103", "大模型请求触发限流，请稍后再试"),
    AI_MODEL_CALL_ERROR("C000104", "大模型调用失败，请稍后重试"),
    AI_MODEL_TIMEOUT("C000105", "大模型响应超时，请稍后重试"),
    AI_TOOL_TIMEOUT("C000106", "业务工具调用超时，请稍后重试"),
    AI_EMBEDDING_ERROR("C000201", "文本向量化（Embedding）调用失败"),
    AI_VECTOR_STORE_ERROR("C000202", "向量数据库操作失败");

    private final String code;
    private final String message;

    AiErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override
    public String code() {
        return code;
    }

    @Override
    public String message() {
        return message;
    }
}
