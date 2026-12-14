package com.couponcopilot.ai.tool;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Agent 工具注册表：自动汇聚所有 AgentTool Bean，并生成 OpenAI 兼容的 tools 定义。
 */
@Component
public class ToolRegistry {

    private final Map<String, AgentTool> toolsByName = new LinkedHashMap<>();

    public ToolRegistry(List<AgentTool> tools) {
        for (AgentTool tool : tools) {
            toolsByName.put(tool.name(), tool);
        }
    }

    public List<Map<String, Object>> listOpenAiToolDefinitions() {
        List<Map<String, Object>> definitions = new ArrayList<>(toolsByName.size());
        for (AgentTool tool : toolsByName.values()) {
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
}
