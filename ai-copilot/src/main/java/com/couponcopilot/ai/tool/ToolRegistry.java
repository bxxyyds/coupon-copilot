package com.couponcopilot.ai.tool;

import com.couponcopilot.common.context.UserRole;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Agent 工具注册表：自动汇聚所有 AgentTool Bean，并按调用方角色做硬裁剪与执行期鉴权。
 */
@Component
public class ToolRegistry {

    private final Map<String, AgentTool> toolsByName = new LinkedHashMap<>();

    public ToolRegistry(List<AgentTool> tools) {
        for (AgentTool tool : tools) {
            toolsByName.put(tool.name(), tool);
        }
    }

    /**
     * 按角色硬过滤可暴露给大模型的 OpenAI tools 定义；未传角色（null）不暴露任何业务工具。
     */
    public List<Map<String, Object>> listOpenAiToolDefinitions(UserRole role) {
        if (role == null) {
            return List.of();
        }
        List<Map<String, Object>> definitions = new ArrayList<>();
        for (AgentTool tool : toolsByName.values()) {
            if (!isAllowed(tool, role)) {
                continue;
            }
            Map<String, Object> fn = new LinkedHashMap<>();
            fn.put("name", tool.name());
            fn.put("description", tool.description());
            fn.put("parameters", tool.parametersSchema());

            Map<String, Object> wrapper = new LinkedHashMap<>();
            wrapper.put("type", "function");
            wrapper.put("function", fn);
            definitions.add(wrapper);
        }
        return definitions;
    }

    public Optional<AgentTool> findByName(String name) {
        if (name == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(toolsByName.get(name));
    }

    /**
     * 校验指定角色是否有权调用该工具。
     */
    public boolean isAllowed(AgentTool tool, UserRole role) {
        if (tool == null || role == null) {
            return false;
        }
        Set<UserRole> allowed = tool.allowedRoles();
        return allowed != null && allowed.contains(role);
    }
}
