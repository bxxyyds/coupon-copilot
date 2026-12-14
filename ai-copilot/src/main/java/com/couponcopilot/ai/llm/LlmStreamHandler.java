package com.couponcopilot.ai.llm;

/**
 * 大模型流式响应回调接口。
 */
public interface LlmStreamHandler {

    /**
     * 收到一段非空增量文本时触发。
     */
    void onDelta(String content);

    /**
     * 流式生成正常结束时触发（仅触发一次）。
     */
    void onComplete();

    /**
     * 发生配置缺失、网络异常、HTTP 错误或协议错误时触发（仅触发一次）。
     */
    void onError(String errorCode, String errorMessage);
}
