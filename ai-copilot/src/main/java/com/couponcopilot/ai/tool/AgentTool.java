package com.couponcopilot.ai.tool;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;

/**
 * Agent 工具统一抽象接口。
 */
public interface AgentTool {

    /**
     * 工具唯一名称（与 OpenAI Function Calling 的 function.name 对应）。
     */
    String name();

    /**
     * 工具用途说明（提供给大模型做工具选择）。
     */
    String description();

    /**
     * 工具参数 JSON Schema（OpenAI parameters 字段）。
     */
    Map<String, Object> parametersSchema();

    /**
     * 执行工具并返回结构化 JSON 字符串给大模型。
     */
    String execute(JsonNode arguments, ToolExecutionContext context);
}
