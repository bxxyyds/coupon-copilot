package com.couponcopilot.ai.tool;

import com.couponcopilot.common.context.UserRole;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;
import java.util.Set;

/**
 * Agent 工具统一抽象接口。
 */
public interface AgentTool {

    /**
     * 工具唯一名称（与 OpenAI Function Calling 的 function.name 对应）。
     */
    String name();

    /**
     * 允许调用该工具的角色白名单（用于发给大模型前硬裁剪及执行期二次校验）。
     */
    Set<UserRole> allowedRoles();

    /**
     * 工具用途说明（提供给大模型做工具选择）。
     */
    String description();

    /**
     * 工具参数 JSON Schema（OpenAI parameters 字段）。
     */
    Map<String, Object> parametersSchema();

    /**
     * 是否为高危写操作（需要经过 HITL 人工二次确认，禁止由大模型直接执行）。
     */
    default boolean requiresConfirmation() {
        return false;
    }

    /**
     * 写工具落库 PENDING 前的前置参数校验；返回 null 表示合法，返回错误文案表示缺参/非法（将反馈给模型继续补全）。
     */
    default String validateArguments(JsonNode arguments, ToolExecutionContext context) {
        return null;
    }

    /**
     * 生成展示在人工确认卡片上的可读中文摘要。
     */
    default String buildConfirmSummary(JsonNode arguments, ToolExecutionContext context) {
        return "确认执行操作：" + name();
    }

    /**
     * 执行工具并返回结构化 JSON 字符串给大模型。
     */
    String execute(JsonNode arguments, ToolExecutionContext context);
}
