package com.couponcopilot.ai.llm;

import java.util.List;

/**
 * 大模型流式响应回调接口。
 */
public interface LlmStreamHandler {

    /**
     * 收到一段非空增量文本时触发。
     */
    void onDelta(String content);

    /**
     * 本轮模型请求调用工具时触发（在流式 tool_calls 分片全部聚合完成后调用一次）。
     */
    default void onToolCalls(List<ToolCall> toolCalls) {
    }

    /**
     * 收到上游返回的 Token 统计时触发（OpenAI stream_options.include_usage 尾包）。
     */
    default void onUsage(int promptTokens, int completionTokens) {
    }

    /**
     * 流式生成正常结束且无工具调用时触发（仅触发一次）。
     */
    void onComplete();

    /**
     * 发生配置缺失、网络异常、HTTP 错误或协议错误时触发（仅触发一次）。
     */
    void onError(String errorCode, String errorMessage);
}
