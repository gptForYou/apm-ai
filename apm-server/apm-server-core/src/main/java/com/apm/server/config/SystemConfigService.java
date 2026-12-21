package com.apm.server.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 系统配置管理服务 —— 读取/保存运行时配置，持久化到 JSON 文件。
 * <p>
 * 配置优先级：系统属性 / 环境变量 > system-config.json > application.yml。
 * JSON 文件中的配置由 {@link SystemConfigEnvironmentPostProcessor} 在启动时注入，
 * 因此保存后需重启服务生效。
 * <p>
 * 界面保存的密钥（ai.apiKey / fix.token）不下发到 system-config.json，
 * 仅以 AES-GCM 加密形式保存在本地未纳入版本控制的密钥文件中；GET 只返回脱敏值。
 * 环境变量（DASHSCOPE_API_KEY / APM_FIX_GIT_TOKEN）优先级高于界面配置。
 */
@Service
public class SystemConfigService {

    private static final Logger logger = LoggerFactory.getLogger(SystemConfigService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SECRET_AI_API_KEY = "ai.apiKey";
    private static final String SECRET_FIX_TOKEN = "fix.token";

    private final Environment environment;
    private final Map<String, Object> config = new LinkedHashMap<>();
    private File configFile;

    public SystemConfigService(Environment environment) {
        this.environment = environment;
    }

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
    @Value("${apm.ai.llm.topP:1.0}")
    private double aiTopP;
    @Value("${apm.ai.llm.topK:0}")
    private int aiTopK;
    @Value("${apm.ai.llm.frequencyPenalty:0.0}")
    private double aiFrequencyPenalty;
    @Value("${apm.ai.llm.presencePenalty:0.0}")
    private double aiPresencePenalty;
    @Value("${apm.ai.llm.stop:}")
    private String aiStop;
    @Value("${apm.ai.llm.seed:}")
    private Integer aiSeed;
    @Value("${apm.ai.llm.extraBody:}")
    private String aiExtraBody;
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
    @Value("${apm.ai.analysis.agent.enabled:true}")
    private boolean aiAgentEnabled;
    @Value("${apm.ai.analysis.agent.maxSteps:4}")
    private int aiAgentMaxSteps;
    @Value("${apm.ai.analysis.agent.maxToolCallsPerStep:3}")
    private int aiAgentMaxToolCallsPerStep;
    @Value("${apm.ai.analysis.agent.maxToolResultChars:4000}")
    private int aiAgentMaxToolResultChars;
    @Value("${apm.ai.analysis.agent.maxDurationMs:120000}")
    private long aiAgentMaxDurationMs;
    @Value("${apm.ai.autonomy.stage:readonly}")
    private String aiAutonomyStage;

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
    @Value("${apm.fix.git.repo-url:}")
    private String fixRepoUrl;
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
        configFile = SystemConfigPaths.resolveConfigFile();
        loadFromFile();
        boolean changed = sanitizeSecrets();
        if (config.isEmpty()) {
            initDefaults();
        } else {
            boolean added = false;
            added |= ensureSection("ai", this::buildAiSection);
            added |= ensureSection("ttl", this::buildTtlSection);
            added |= ensureSection("arthas", this::buildArthasSection);
            added |= ensureSection("fix", this::buildFixSection);
            added |= ensureAiAutonomy();
            added |= ensureAiLlmFields();
            boolean synced = normalizeExistingAi();
            if (changed || added || synced) {
                saveToFile();
            }
        }
        logger.info("[SystemConfig] Loaded config from {}", configFile.getAbsolutePath());
    }

    private void initDefaults() {
        config.put("ai", buildAiSection());
        config.put("ttl", buildTtlSection());
        config.put("arthas", buildArthasSection());
        config.put("fix", buildFixSection());
        saveToFile();
    }

    private Map<String, Object> buildAiSection() {
        Map<String, Object> ai = new LinkedHashMap<>();
        ai.put("enabled", aiEnabled);
        ai.put("endpoint", aiEndpoint);
        // 密钥不落盘复制环境变量值，保留空串；GET 时会显示环境变量对应的脱敏值
        ai.put("apiKey", "");
        ai.put("model", aiModel);
        ai.put("timeoutMs", aiTimeoutMs);
        ai.put("maxTokens", aiMaxTokens);
        ai.put("temperature", aiTemperature);
        ai.put("topP", aiTopP);
        ai.put("topK", aiTopK);
        ai.put("frequencyPenalty", aiFrequencyPenalty);
        ai.put("presencePenalty", aiPresencePenalty);
        ai.put("stop", aiStop == null ? "" : aiStop);
        ai.put("seed", aiSeed);
        ai.put("extraBody", aiExtraBody == null ? "" : aiExtraBody);
        Map<String, Object> aiCache = new LinkedHashMap<>();
        aiCache.put("enabled", aiCacheEnabled);
        aiCache.put("maxEntries", aiCacheMaxEntries);
        aiCache.put("ttlMinutes", aiCacheTtlMinutes);
        ai.put("cache", aiCache);
        Map<String, Object> aiAutonomy = new LinkedHashMap<>();
        aiAutonomy.put("stage", normalizeStage(aiAutonomyStage));
        ai.put("autonomy", aiAutonomy);
        Map<String, Object> aiAnalysis = new LinkedHashMap<>();
        aiAnalysis.put("maxLogsPerRequest", aiMaxLogsPerRequest);
        aiAnalysis.put("windowMs", aiAnalysisWindowMs);
        aiAnalysis.put("minErrorCount", aiMinErrorCount);
        Map<String, Object> aiAgent = new LinkedHashMap<>();
        aiAgent.put("enabled", aiAgentEnabled);
        aiAgent.put("maxSteps", aiAgentMaxSteps);
        aiAgent.put("maxToolCallsPerStep", aiAgentMaxToolCallsPerStep);
        aiAgent.put("maxToolResultChars", aiAgentMaxToolResultChars);
        aiAgent.put("maxDurationMs", aiAgentMaxDurationMs);
        aiAnalysis.put("agent", aiAgent);
        ai.put("analysis", aiAnalysis);
        return ai;
    }

    private Map<String, Object> buildTtlSection() {
        Map<String, Object> ttl = new LinkedHashMap<>();
        ttl.put("enabled", ttlEnabled);
        ttl.put("retentionDays", ttlRetentionDays);
        ttl.put("cleanupIntervalHours", ttlCleanupIntervalHours);
        return ttl;
    }

    private Map<String, Object> buildArthasSection() {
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
        return arthas;
    }

    private Map<String, Object> buildFixSection() {
        Map<String, Object> fix = new LinkedHashMap<>();
        fix.put("enabled", fixEnabled);
        fix.put("repoUrl", fixRepoUrl);
        fix.put("token", "");
        fix.put("defaultBranch", fixDefaultBranch);
        fix.put("branchPrefix", fixBranchPrefix);
        fix.put("createBranch", fixCreateBranch);
        fix.put("buildEnabled", fixBuildEnabled);
        fix.put("buildCommand", fixBuildCommand);
        fix.put("buildTimeoutMs", fixBuildTimeoutMs);
        fix.put("maxTokens", fixMaxTokens);
        fix.put("temperature", fixTemperature);
        return fix;
    }

    private boolean ensureSection(String key, java.util.function.Supplier<Map<String, Object>> builder) {
        if (!config.containsKey(key)) {
            config.put(key, builder.get());
            logger.info("[SystemConfig] Added missing section '{}'", key);
            return true;
        }
        return false;
    }

    /**
     * 兼容旧配置文件：补齐 ai.autonomy 阶段字段。
     */
    @SuppressWarnings("unchecked")
    private boolean ensureAiAutonomy() {
        Object aiObj = config.get("ai");
        if (!(aiObj instanceof Map)) {
            return false;
        }
        Map<String, Object> ai = (Map<String, Object>) aiObj;
        if (ai.get("autonomy") instanceof Map) {
            return false;
        }
        Map<String, Object> autonomy = new LinkedHashMap<>();
        autonomy.put("stage", normalizeStage(aiAutonomyStage));
        ai.put("autonomy", autonomy);
        logger.info("[SystemConfig] Added missing section 'ai.autonomy'");
        return true;
    }

    /**
     * 兼容旧配置文件：补齐 ai 段大模型通用参数默认值。
     */
    @SuppressWarnings("unchecked")
    private boolean ensureAiLlmFields() {
        Object aiObj = config.get("ai");
        if (!(aiObj instanceof Map)) {
            return false;
        }
        Map<String, Object> ai = (Map<String, Object>) aiObj;
        boolean added = false;
        added |= putIfAbsent(ai, "topP", aiTopP);
        added |= putIfAbsent(ai, "topK", aiTopK);
        added |= putIfAbsent(ai, "frequencyPenalty", aiFrequencyPenalty);
        added |= putIfAbsent(ai, "presencePenalty", aiPresencePenalty);
        added |= putIfAbsent(ai, "stop", aiStop == null ? "" : aiStop);
        added |= putIfAbsent(ai, "seed", aiSeed);
        added |= putIfAbsent(ai, "extraBody", aiExtraBody == null ? "" : aiExtraBody);
        if (added) {
            logger.info("[SystemConfig] Added missing ai LLM parameter defaults");
        }
        return added;
    }

    private boolean putIfAbsent(Map<String, Object> map, String key, Object value) {
        if (!map.containsKey(key)) {
            map.put(key, value);
            return true;
        }
        return false;
    }

    private String normalizeStage(String stage) {
        if (stage == null) {
            return "readonly";
        }
        String value = stage.trim();
        switch (value) {
            case "off":
            case "readonly":
            case "confirm-fix":
            case "auto-fix":
            case "autonomous":
                return value;
            default:
                return "readonly";
        }
    }

    /**
     * 校验并归一化 AI 自动化阶段；阶段是唯一开关：
     * off 关闭 AI 接口与 Agent，其余阶段启用 AI 接口与只读 Agent。
     * 返回值表示配置是否发生变化。
     */
    @SuppressWarnings("unchecked")
    private boolean normalizeAutonomy(Map<String, Object> aiSection) {
        Object autonomyObj = aiSection.get("autonomy");
        if (!(autonomyObj instanceof Map)) {
            return false;
        }
        Map<String, Object> autonomy = (Map<String, Object>) autonomyObj;
        String stage = normalizeStage(autonomy.get("stage") == null ? null : String.valueOf(autonomy.get("stage")));
        boolean changed = !stage.equals(autonomy.get("stage"));
        autonomy.put("stage", stage);

        boolean enabled = !"off".equals(stage);
        if (!Boolean.valueOf(enabled).equals(aiSection.get("enabled"))) {
            aiSection.put("enabled", enabled);
            changed = true;
        }
        Object analysisObj = aiSection.get("analysis");
        if (analysisObj instanceof Map) {
            Map<String, Object> analysis = (Map<String, Object>) analysisObj;
            Object agentObj = analysis.get("agent");
            if (agentObj instanceof Map) {
                Map<String, Object> agent = (Map<String, Object>) agentObj;
                if (!Boolean.valueOf(enabled).equals(agent.get("enabled"))) {
                    agent.put("enabled", enabled);
                    changed = true;
                }
            }
        }
        return changed;
    }

    /**
     * 按阶段同步 fix.enabled：阶段 2/3/4 启用修复，off/readonly 禁用。
     */
    @SuppressWarnings("unchecked")
    private boolean syncFixEnabledFromStage() {
        Object aiObj = config.get("ai");
        Object fixObj = config.get("fix");
        if (!(aiObj instanceof Map) || !(fixObj instanceof Map)) {
            return false;
        }
        Object autonomyObj = ((Map<String, Object>) aiObj).get("autonomy");
        if (!(autonomyObj instanceof Map)) {
            return false;
        }
        String stage = normalizeStage(String.valueOf(((Map<String, Object>) autonomyObj).get("stage")));
        boolean enabled = "confirm-fix".equals(stage) || "auto-fix".equals(stage) || "autonomous".equals(stage);
        Map<String, Object> fix = (Map<String, Object>) fixObj;
        if (!Boolean.valueOf(enabled).equals(fix.get("enabled"))) {
            fix.put("enabled", enabled);
            return true;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private boolean normalizeExistingAi() {
        Object aiObj = config.get("ai");
        if (!(aiObj instanceof Map)) {
            return false;
        }
        Map<String, Object> ai = (Map<String, Object>) aiObj;
        boolean changed = normalizeAutonomy(ai);
        changed |= syncFixEnabledFromStage();
        return changed;
    }

    /**
     * 校验并归一化大模型通用参数，避免非法值写入配置。
     */
    private void normalizeLlmParams(Map<String, Object> aiSection) {
        if (aiSection.containsKey("topP")) {
            aiSection.put("topP", clamp(asDouble(aiSection.get("topP"), 1.0), 0.0, 1.0));
        }
        if (aiSection.containsKey("topK")) {
            aiSection.put("topK", Math.max(0, asInt(aiSection.get("topK"), 0)));
        }
        if (aiSection.containsKey("frequencyPenalty")) {
            aiSection.put("frequencyPenalty", clamp(asDouble(aiSection.get("frequencyPenalty"), 0.0), -2.0, 2.0));
        }
        if (aiSection.containsKey("presencePenalty")) {
            aiSection.put("presencePenalty", clamp(asDouble(aiSection.get("presencePenalty"), 0.0), -2.0, 2.0));
        }
        if (aiSection.containsKey("stop")) {
            Object stop = aiSection.get("stop");
            aiSection.put("stop", stop == null ? "" : String.valueOf(stop).trim());
        }
        if (aiSection.containsKey("seed")) {
            Object seed = aiSection.get("seed");
            if (seed == null || String.valueOf(seed).trim().isEmpty()) {
                aiSection.put("seed", null);
            } else {
                int parsed = asInt(seed, Integer.MIN_VALUE);
                if (parsed == Integer.MIN_VALUE) {
                    aiSection.put("seed", null);
                } else {
                    aiSection.put("seed", parsed);
                }
            }
        }
        if (aiSection.containsKey("extraBody")) {
            Object extra = aiSection.get("extraBody");
            String text = extra == null ? "" : String.valueOf(extra).trim();
            if (!text.isEmpty()) {
                try {
                    if (!MAPPER.readTree(text).isObject()) {
                        text = "";
                    }
                } catch (Exception e) {
                    logger.warn("[SystemConfig] Invalid ai.extraBody JSON ignored: {}", e.getMessage());
                    text = "";
                }
            }
            aiSection.put("extraBody", text);
        }
    }

    private double asDouble(Object value, double fallback) {
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (Exception e) {
            return fallback;
        }
    }

    private int asInt(Object value, int fallback) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        try {
            return (int) Math.round(Double.parseDouble(String.valueOf(value)));
        } catch (Exception e) {
            return fallback;
        }
    }

    private double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    public synchronized Map<String, Object> getConfig() {
        Map<String, Object> copy = copyMap(config);
        maskSectionSecrets("ai", copy);
        maskSectionSecrets("fix", copy);
        return copy;
    }

    /**
     * 解析界面提交的 AI API Key：
     * 脱敏值（包含 ****）沿用已保存/环境变量中的密钥；空值表示不使用密钥（如本地 Ollama）。
     */
    public String resolveAiApiKey(String submitted) {
        if (submitted == null) {
            return effectiveSecret(SECRET_AI_API_KEY, "DASHSCOPE_API_KEY", aiApiKey);
        }
        if (submitted.contains("****")) {
            return effectiveSecret(SECRET_AI_API_KEY, "DASHSCOPE_API_KEY", aiApiKey);
        }
        return submitted.trim();
    }

    @SuppressWarnings("unchecked")
    public synchronized Map<String, Object> getConfig(String section) {
        Object sectionObj = config.get(section);
        if (!(sectionObj instanceof Map)) {
            return new LinkedHashMap<>();
        }
        Map<String, Object> copy = copyMap((Map<String, Object>) sectionObj);
        Map<String, Object> wrapper = new LinkedHashMap<>();
        wrapper.put(section, copy);
        maskSectionSecrets(section, wrapper);
        return copy;
    }

    public synchronized void updateConfig(String section, Map<String, Object> sectionConfig) {
        Map<String, Object> input = sectionConfig == null
                ? Collections.<String, Object>emptyMap() : sectionConfig;
        updateStoredSecret(section, input);
        Map<String, Object> existing = getSectionMap(config, section);
        Map<String, Object> merged = mergeMaps(existing, input);
        stripSecret(section, merged);
        if ("ai".equals(section)) {
            normalizeAutonomy(merged);
            normalizeLlmParams(merged);
        }
        config.put(section, merged);
        syncFixEnabledFromStage();
        saveToFile();
        logger.info("[SystemConfig] Updated section '{}': {}", section, merged.keySet());
    }

    @SuppressWarnings("unchecked")
    public synchronized void updateAll(Map<String, Object> newConfig) {
        if (newConfig == null) {
            return;
        }
        for (Map.Entry<String, Object> entry : newConfig.entrySet()) {
            String section = entry.getKey();
            Object value = entry.getValue();
            if (value instanceof Map) {
                Map<String, Object> input = (Map<String, Object>) value;
                updateStoredSecret(section, input);
                Map<String, Object> existing = getSectionMap(config, section);
                Map<String, Object> merged = mergeMaps(existing, input);
                stripSecret(section, merged);
                if ("ai".equals(section)) {
                    normalizeAutonomy(merged);
                    normalizeLlmParams(merged);
                }
                config.put(section, merged);
            } else {
                config.put(section, deepCopyValue(value));
            }
        }
        syncFixEnabledFromStage();
        saveToFile();
        logger.info("[SystemConfig] Updated all config: {}", config.keySet());
    }

    /**
     * 根据界面提交的密钥字段更新加密密钥存储：
     * <ul>
     *   <li>脱敏占位值（包含 ****）视为“未修改”，保留原密钥；</li>
     *   <li>空字符串视为清除已保存的密钥；</li>
     *   <li>其他值视为新密钥，AES-GCM 加密后保存。</li>
     * </ul>
     * 提交的密钥永远不会写入 system-config.json。
     */
    private void updateStoredSecret(String section, Map<String, Object> input) {
        if (input == null) {
            return;
        }
        String field;
        String storeKey;
        String envName;
        if ("ai".equals(section)) {
            field = "apiKey";
            storeKey = SECRET_AI_API_KEY;
            envName = "DASHSCOPE_API_KEY";
        } else if ("fix".equals(section)) {
            field = "token";
            storeKey = SECRET_FIX_TOKEN;
            envName = "APM_FIX_GIT_TOKEN";
        } else {
            return;
        }
        if (!input.containsKey(field)) {
            return;
        }
        Object rawValue = input.get(field);
        if (!(rawValue instanceof String)) {
            return;
        }
        String submitted = ((String) rawValue).trim();
        if (submitted.contains("****")) {
            return;
        }
        Map<String, String> secrets = SecretStore.load(configFile);
        if (submitted.isEmpty()) {
            if (secrets.remove(storeKey) != null) {
                SecretStore.save(configFile, secrets);
            }
            if (!hasEnvOverride(envName)) {
                setRuntimeSecret(section, "");
            }
            return;
        }
        secrets.put(storeKey, submitted);
        SecretStore.save(configFile, secrets);
        if (!hasEnvOverride(envName)) {
            setRuntimeSecret(section, submitted);
        }
    }

    private void setRuntimeSecret(String section, String value) {
        if ("ai".equals(section)) {
            aiApiKey = value;
        } else if ("fix".equals(section)) {
            fixToken = value;
        }
    }

    private boolean hasEnvOverride(String envName) {
        String envValue = environment == null ? null : environment.getProperty(envName);
        if (envValue == null || envValue.trim().isEmpty()) {
            envValue = System.getenv(envName);
        }
        return envValue != null && !envValue.trim().isEmpty();
    }

    private String effectiveSecret(String storeKey, String envName, String runtimeValue) {
        String envValue = environment == null ? null : environment.getProperty(envName);
        if (envValue == null || envValue.trim().isEmpty()) {
            envValue = System.getenv(envName);
        }
        if (envValue != null && !envValue.trim().isEmpty()) {
            return envValue.trim();
        }
        Map<String, String> stored = SecretStore.load(configFile);
        String saved = stored.get(storeKey);
        if (saved != null && !saved.trim().isEmpty()) {
            return saved;
        }
        return runtimeValue == null ? "" : runtimeValue;
    }

    /**
     * 读取 JSON 文件（由 EnvironmentPostProcessor 在启动早期同样读取）。
     */
    private void loadFromFile() {
        if (configFile.exists()) {
            try {
                Map<String, Object> loaded = MAPPER.readValue(configFile, Map.class);
                config.clear();
                if (loaded != null) {
                    config.putAll(loaded);
                }
            } catch (Exception e) {
                logger.warn("[SystemConfig] Failed to load config file: {}", e.getMessage());
            }
        }
    }

    private boolean sanitizeSecrets() {
        boolean changed = false;
        changed |= sanitizeSecretField("ai", "apiKey");
        changed |= sanitizeSecretField("fix", "token");
        return changed;
    }

    /**
     * 清理 JSON 文件中遗留的明文/脱敏密钥；密钥只保存在加密密钥文件或环境变量中。
     */
    @SuppressWarnings("unchecked")
    private boolean sanitizeSecretField(String section, String field) {
        Object sectionObj = config.get(section);
        if (!(sectionObj instanceof Map)) {
            return false;
        }
        Map<String, Object> map = (Map<String, Object>) sectionObj;
        Object value = map.get(field);
        if (value instanceof String && !((String) value).isEmpty()) {
            map.put(field, "");
            return true;
        }
        return false;
    }

    private void saveToFile() {
        try {
            File parent = configFile.getAbsoluteFile().getParentFile();
            if (parent != null && !parent.exists()) {
                Files.createDirectories(parent.toPath());
            }
            MAPPER.writerWithDefaultPrettyPrinter().writeValue(configFile, config);
        } catch (Exception e) {
            logger.warn("[SystemConfig] Failed to save config file: {}", e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private void maskSectionSecrets(String section, Map<String, Object> container) {
        Object sectionObj = container.get(section);
        if (!(sectionObj instanceof Map)) {
            return;
        }
        Map<String, Object> sec = (Map<String, Object>) sectionObj;
        if ("ai".equals(section)) {
            String effective = effectiveSecret(SECRET_AI_API_KEY, "DASHSCOPE_API_KEY", aiApiKey);
            sec.put("apiKey", maskKey(effective));
        } else if ("fix".equals(section)) {
            String effective = effectiveSecret(SECRET_FIX_TOKEN, "APM_FIX_GIT_TOKEN", fixToken);
            sec.put("token", maskKey(effective));
        }
    }

    private void stripSecret(String section, Map<String, Object> sectionMap) {
        String field = "ai".equals(section) ? "apiKey" : "fix".equals(section) ? "token" : null;
        if (field != null && sectionMap.containsKey(field)) {
            sectionMap.put(field, "");
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getSectionMap(Map<String, Object> root, String section) {
        Object value = root.get(section);
        if (value instanceof Map) {
            return copyMap((Map<String, Object>) value);
        }
        return new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> mergeMaps(Map<String, Object> base, Map<String, Object> overlay) {
        Map<String, Object> result = copyMap(base);
        if (overlay == null) {
            return result;
        }
        for (Map.Entry<String, Object> entry : overlay.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            Object baseValue = result.get(key);
            if (value instanceof Map && baseValue instanceof Map) {
                result.put(key, mergeMaps((Map<String, Object>) baseValue, (Map<String, Object>) value));
            } else {
                result.put(key, deepCopyValue(value));
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> copyMap(Map<String, Object> source) {
        Map<String, Object> copy = new LinkedHashMap<>();
        if (source == null) {
            return copy;
        }
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            copy.put(entry.getKey(), deepCopyValue(entry.getValue()));
        }
        return copy;
    }

    @SuppressWarnings("unchecked")
    private Object deepCopyValue(Object value) {
        if (value instanceof Map) {
            return copyMap((Map<String, Object>) value);
        }
        if (value instanceof List) {
            List<Object> list = new ArrayList<>();
            for (Object item : (List<Object>) value) {
                list.add(deepCopyValue(item));
            }
            return list;
        }
        return value;
    }

    private String maskKey(String key) {
        if (key == null || key.isEmpty()) {
            return "";
        }
        if (key.length() <= 8) {
            return "****";
        }
        return key.substring(0, 4) + "****" + key.substring(key.length() - 4);
    }
}
