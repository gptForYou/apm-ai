package com.apm.server.agentscope.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工具 JSON Schema 构造辅助，供 AI 与修复侧共享。
 */
public final class AgentScopeSchemas {

    private AgentScopeSchemas() {
    }

    public static Map<String, Object> object(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties == null ? new LinkedHashMap<>() : properties);
        schema.put("required", required == null ? List.of() : required);
        schema.put("additionalProperties", false);
        return schema;
    }

    public static Map<String, Object> string(String description) {
        return typed("string", description);
    }

    public static Map<String, Object> integer(String description, int min, int max) {
        Map<String, Object> schema = typed("integer", description);
        schema.put("minimum", min);
        schema.put("maximum", max);
        return schema;
    }

    public static Map<String, Object> number(String description, double min) {
        Map<String, Object> schema = typed("number", description);
        schema.put("minimum", min);
        return schema;
    }

    public static Map<String, Object> bool(String description) {
        return typed("boolean", description);
    }

    private static Map<String, Object> typed(String type, String description) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", type);
        if (description != null && !description.isEmpty()) {
            schema.put("description", description);
        }
        return schema;
    }
}
