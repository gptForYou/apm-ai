package com.apm.server.config;

import com.apm.server.ai.AiProperties;
import com.apm.server.ai.LlmClient;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * 系统配置 REST API —— 读取 / 保存系统设置（AI / TTL / Arthas）。
 */
@RestController
@RequestMapping("/api/config")
@CrossOrigin(origins = "*")
public class SystemConfigController {

    private final SystemConfigService configService;

    public SystemConfigController(SystemConfigService configService) {
        this.configService = configService;
    }

    /**
     * 获取全部配置
     * GET /api/config
     */
    @GetMapping
    public ResponseEntity<Map<String, Object>> getConfig() {
        return ResponseEntity.ok(configService.getConfig());
    }

    /**
     * 获取指定分区配置
     * GET /api/config/{section}   (ai / ttl / arthas)
     */
    @GetMapping("/{section}")
    public ResponseEntity<Map<String, Object>> getSection(@PathVariable String section) {
        Map<String, Object> sectionConfig = configService.getConfig(section);
        if (sectionConfig.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(sectionConfig);
    }

    /**
     * 更新指定分区配置
     * PUT /api/config/{section}
     * Body: { "enabled": true, "endpoint": "...", ... }
     */
    @PutMapping("/{section}")
    public ResponseEntity<Map<String, Object>> updateSection(
            @PathVariable String section,
            @RequestBody Map<String, Object> sectionConfig) {
        configService.updateConfig(section, sectionConfig);
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("section", section);
        result.put("message", "配置已保存，重启后生效（密钥已加密保存，界面仅显示脱敏值）");
        return ResponseEntity.ok(result);
    }

    /**
     * 使用当前表单值测试模型连接，不需要先保存配置。
     * POST /api/config/ai/test
     * Body: { endpoint, apiKey, model, timeoutMs }
     */
    @PostMapping("/ai/test")
    public ResponseEntity<Map<String, Object>> testAi(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> result = new HashMap<>();
        String endpoint = stringValue(body, "endpoint");
        String model = stringValue(body, "model");
        String submittedKey = stringValue(body, "apiKey");
        int timeoutMs = intValue(body, "timeoutMs", 30000);

        if (endpoint == null || endpoint.isEmpty()) {
            result.put("connected", false);
            result.put("error", "Base URL 不能为空");
            return ResponseEntity.ok(result);
        }
        if (model == null || model.isEmpty()) {
            result.put("connected", false);
            result.put("error", "模型 ID 不能为空");
            return ResponseEntity.ok(result);
        }

        AiProperties.Llm llm = new AiProperties.Llm();
        llm.setEndpoint(endpoint);
        llm.setModel(model);
        llm.setApiKey(configService.resolveAiApiKey(submittedKey));
        llm.setTimeoutMs(Math.max(3000, Math.min(60000, timeoutMs)));
        llm.setMaxTokens(64);
        llm.setTemperature(0.0);

        long start = System.currentTimeMillis();
        try {
            String reply = new LlmClient(llm).chat("Reply with exactly: OK");
            result.put("connected", reply != null && !reply.trim().isEmpty());
            result.put("latencyMs", System.currentTimeMillis() - start);
            result.put("endpoint", endpoint);
            result.put("model", model);
            result.put("reply", reply);
        } catch (Exception e) {
            result.put("connected", false);
            result.put("latencyMs", System.currentTimeMillis() - start);
            result.put("endpoint", endpoint);
            result.put("model", model);
            result.put("error", friendlyLlmError(e.getMessage()));
        }
        return ResponseEntity.ok(result);
    }

    private static String friendlyLlmError(String message) {
        if (message == null || message.trim().isEmpty()) {
            return "连接失败，请检查 Base URL、模型 ID 和 API Key";
        }
        String lower = message.toLowerCase();
        if (lower.contains("status 429") || lower.contains("rate_limit") || lower.contains("too many requests")) {
            return "模型被限流或免费额度已用尽，请更换模型或稍后重试";
        }
        if (lower.contains("status 401") || lower.contains("invalid_api_key") || lower.contains("authentication")) {
            return "API Key 无效或无权限，请检查密钥";
        }
        if (lower.contains("status 404") || lower.contains("model_not_found") || lower.contains("model is not found")) {
            return "模型 ID 不存在或当前账号无权限，请重新选择模型";
        }
        return message;
    }

    private static String stringValue(Map<String, Object> body, String key) {
        if (body == null || body.get(key) == null) {
            return null;
        }
        return String.valueOf(body.get(key)).trim();
    }

    private static int intValue(Map<String, Object> body, String key, int defaultValue) {
        if (body == null || body.get(key) == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(String.valueOf(body.get(key)).trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * 更新全部配置
     * PUT /api/config
     * Body: { "ai": {...}, "ttl": {...}, "arthas": {...} }
     */
    @PutMapping
    public ResponseEntity<Map<String, Object>> updateAll(@RequestBody Map<String, Object> newConfig) {
        configService.updateAll(newConfig);
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("message", "配置已保存，重启后生效（密钥已加密保存，界面仅显示脱敏值）");
        return ResponseEntity.ok(result);
    }
}
