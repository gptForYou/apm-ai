package com.apm.server.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 系统配置管理服务 —— 读取/保存运行时配置，持久化到 JSON 文件。
 * <p>
 * 配置变更后需重启生效（AI / TTL / Arthas 均为启动时绑定）。
 */
@Service
public class SystemConfigService {

    private static final Logger logger = LoggerFactory.getLogger(SystemConfigService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CONFIG_FILE = "system-config.json";

    private final Map<String, Object> config = new LinkedHashMap<>();
    private File configFile;

    // --- AI defaults from application.yml ---
    @Value("${apm.ai.llm.endpoint:https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions}")
    private String aiEndpoint;
    @Value("${apm.ai.llm.apiKey:}")
    private String aiApiKey;
    @Value("${apm.ai.llm.model:qwen-plus}")
    private String aiModel;
    @Value("${apm.ai.llm.timeoutMs:60000}")
    private int aiTimeoutMs;
    @Value("${apm.ai.llm.maxTokens:2048}")
    private int aiMaxTokens;
    @Value("${apm.ai.llm.temperature:0.3}")
    private double aiTemperature;
    @Value("${apm.ai.enabled:true}")
    private boolean aiEnabled;
    @Value("${apm.ai.cache.enabled:true}")
    private boolean aiCacheEnabled;
    @Value("${apm.ai.cache.maxEntries:200}")
    private int aiCacheMaxEntries;
    @Value("${apm.ai.cache.ttlMinutes:30}")
    private int aiCacheTtlMinutes;
    @Value("${apm.ai.analysis.maxLogsPerRequest:50}")
    private int aiMaxLogsPerRequest;
    @Value("${apm.ai.analysis.windowMs:3600000}")
    private long aiAnalysisWindowMs;
    @Value("${apm.ai.analysis.minErrorCount:3}")
    private int aiMinErrorCount;

    // --- TTL defaults ---
    @Value("${apm.ttl.enabled:true}")
    private boolean ttlEnabled;
    @Value("${apm.ttl.retentionDays:7}")
    private int ttlRetentionDays;
    @Value("${apm.ttl.cleanupIntervalHours:6}")
    private int ttlCleanupIntervalHours;

    // --- Arthas defaults ---
    @Value("${apm.diagnose.enabled:true}")
    private boolean diagnoseEnabled;
    @Value("${apm.diagnose.base-url:http://127.0.0.1:8563}")
    private String diagnoseBaseUrl;
    @Value("${apm.diagnose.exec-timeout-ms:20000}")
    private int diagnoseExecTimeoutMs;
    @Value("${apm.diagnose.auto-enabled:true}")
    private boolean diagnoseAutoEnabled;
    @Value("${apm.diagnose.slow-threshold-ms:2000}")
    private int diagnoseSlowThresholdMs;
    @Value("${apm.diagnose.error-auto-diagnose:true}")
    private boolean diagnoseErrorAutoDiagnose;
    @Value("${apm.diagnose.auto-rate-limit-per-minute:6}")
    private int diagnoseAutoRateLimit;
    @Value("${apm.diagnose.manual-rate-limit-per-minute:30}")
    private int diagnoseManualRateLimit;
    @Value("${apm.diagnose.max-results:200}")
    private int diagnoseMaxResults;

    // --- Fix defaults ---
    @Value("${apm.fix.enabled:false}")
    private boolean fixEnabled;
    @Value("${apm.fix.git.default-branch:main}")
    private String fixDefaultBranch;
    @Value("${apm.fix.git.token:}")
    private String fixToken;
    @Value("${apm.fix.push.branch-prefix:fix/apm-ai}")
    private String fixBranchPrefix;
    @Value("${apm.fix.push.create-branch:true}")
    private boolean fixCreateBranch;
    @Value("${apm.fix.build.enabled:true}")
    private boolean fixBuildEnabled;
    @Value("${apm.fix.build.command:mvn compile -q -DskipTests}")
    private String fixBuildCommand;
    @Value("${apm.fix.build.timeout-ms:120000}")
    private int fixBuildTimeoutMs;
    @Value("${apm.fix.agent.max-tokens:4096}")
    private int fixMaxTokens;
    @Value("${apm.fix.agent.temperature:0.1}")
    private double fixTemperature;

    @PostConstruct
    public void init() {
        configFile = new File(CONFIG_FILE);
        loadFromFile();
        if (config.isEmpty()) {
            initDefaults();
        } else {
            ensureSection("fix", this::initFixDefaults);
        }
        logger.info("[SystemConfig] Loaded config from {}", configFile.getAbsolutePath());
    }

    private void initDefaults() {
        Map<String, Object> ai = new LinkedHashMap<>();
        ai.put("enabled", aiEnabled);
        ai.put("endpoint", aiEndpoint);
        ai.put("apiKey", maskKey(aiApiKey));
        ai.put("model", aiModel);
        ai.put("timeoutMs", aiTimeoutMs);
        ai.put("maxTokens", aiMaxTokens);
        ai.put("temperature", aiTemperature);
        Map<String, Object> aiCache = new LinkedHashMap<>();
        aiCache.put("enabled", aiCacheEnabled);
        aiCache.put("maxEntries", aiCacheMaxEntries);
        aiCache.put("ttlMinutes", aiCacheTtlMinutes);
        ai.put("cache", aiCache);
        Map<String, Object> aiAnalysis = new LinkedHashMap<>();
        aiAnalysis.put("maxLogsPerRequest", aiMaxLogsPerRequest);
        aiAnalysis.put("windowMs", aiAnalysisWindowMs);
        aiAnalysis.put("minErrorCount", aiMinErrorCount);
        ai.put("analysis", aiAnalysis);
        config.put("ai", ai);

        Map<String, Object> ttl = new LinkedHashMap<>();
        ttl.put("enabled", ttlEnabled);
        ttl.put("retentionDays", ttlRetentionDays);
        ttl.put("cleanupIntervalHours", ttlCleanupIntervalHours);
        config.put("ttl", ttl);

        Map<String, Object> arthas = new LinkedHashMap<>();
        arthas.put("enabled", diagnoseEnabled);
        arthas.put("baseUrl", diagnoseBaseUrl);
        arthas.put("execTimeoutMs", diagnoseExecTimeoutMs);
        arthas.put("autoEnabled", diagnoseAutoEnabled);
        arthas.put("slowThresholdMs", diagnoseSlowThresholdMs);
        arthas.put("errorAutoDiagnose", diagnoseErrorAutoDiagnose);
        arthas.put("autoRateLimitPerMinute", diagnoseAutoRateLimit);
        arthas.put("manualRateLimitPerMinute", diagnoseManualRateLimit);
        arthas.put("maxResults", diagnoseMaxResults);
        config.put("arthas", arthas);

        initFixDefaults();

        saveToFile();
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> getConfig() {
        return new LinkedHashMap<>(config);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> getConfig(String section) {
        Object sectionObj = config.get(section);
        if (sectionObj instanceof Map) {
            return new LinkedHashMap<>((Map<String, Object>) sectionObj);
        }
        return new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    private void ensureSection(String key, Runnable initializer) {
        if (!config.containsKey(key)) {
            initializer.run();
            saveToFile();
            logger.info("[SystemConfig] Added missing section '{}'", key);
        }
    }

    @SuppressWarnings("unchecked")
    private void initFixDefaults() {
        Map<String, Object> fix = new LinkedHashMap<>();
        fix.put("enabled", fixEnabled);
        fix.put("repoUrl", "");
        fix.put("token", maskKey(fixToken));
        fix.put("defaultBranch", fixDefaultBranch);
        fix.put("branchPrefix", fixBranchPrefix);
        fix.put("createBranch", fixCreateBranch);
        fix.put("buildEnabled", fixBuildEnabled);
        fix.put("buildCommand", fixBuildCommand);
        fix.put("buildTimeoutMs", fixBuildTimeoutMs);
        fix.put("maxTokens", fixMaxTokens);
        fix.put("temperature", fixTemperature);
        config.put("fix", fix);
    }

    public void updateConfig(String section, Map<String, Object> sectionConfig) {
        config.put(section, sectionConfig);
        saveToFile();
        logger.info("[SystemConfig] Updated section '{}': {}", section, sectionConfig.keySet());
    }

    public void updateAll(Map<String, Object> newConfig) {
        config.clear();
        config.putAll(newConfig);
        saveToFile();
        logger.info("[SystemConfig] Updated all config: {}", config.keySet());
    }

    private void loadFromFile() {
        if (configFile.exists()) {
            try {
                Map<String, Object> loaded = MAPPER.readValue(configFile, Map.class);
                config.clear();
                config.putAll(loaded);
            } catch (Exception e) {
                logger.warn("[SystemConfig] Failed to load config file: {}", e.getMessage());
            }
        }
    }

    private void saveToFile() {
        try {
            MAPPER.writerWithDefaultPrettyPrinter().writeValue(configFile, config);
        } catch (Exception e) {
            logger.warn("[SystemConfig] Failed to save config file: {}", e.getMessage());
        }
    }

    private String maskKey(String key) {
        if (key == null || key.length() <= 8) {
            return key;
        }
        return key.substring(0, 4) + "****" + key.substring(key.length() - 4);
    }
}
