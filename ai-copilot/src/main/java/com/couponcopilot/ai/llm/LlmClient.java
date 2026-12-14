package com.couponcopilot.ai.llm;

/**
 * 大模型流式客户端抽象接口，便于后续平滑扩展多模型路由与降级。
 */
public interface LlmClient {

    /**
     * 发起异步流式对话，返回用于主动中断上游请求的取消句柄。
     */
    Runnable streamChat(LlmStreamRequest request, LlmStreamHandler handler);

    /**
     * 获取当前配置的模型名称。
     */
    String getModelName();
}
