package com.couponcopilot.ai.rag.intent;

/**
 * AI 对话粗分流意图枚举：
 * - CHAT：寒暄与能力介绍（不检索、不带工具）
 * - QA：规则/状态机/错误码/排障知识问答（触发向量检索 + 引用溯源，不带业务工具）
 * - ACTION：查数/试算/建券/补库存/下线/领券等业务操作（不触发检索，按角色裁剪工具走 Function Calling + HITL）
 */
public enum ChatIntent {
    CHAT,
    QA,
    ACTION
}
