package com.apm.server.config;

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
