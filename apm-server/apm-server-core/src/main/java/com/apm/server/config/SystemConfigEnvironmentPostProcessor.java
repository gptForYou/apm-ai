package com.apm.server.config;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 将 system-config.json 中的配置注入 Spring Environment。
 * <p>
 * 优先级：系统属性 / 环境变量 > system-config.json > application.yml。
 * 这样系统设置页保存的 AI / 修复 / TTL / Arthas 配置在重启后真正生效，
 * 且 {@code @ConditionalOnProperty} 与 {@code @ConfigurationProperties} 也能读取到。
 * <p>
 * 密钥（ai.apiKey / fix.token / ai.agentscope.redisPassword）不写入 system-config.json，也不从 JSON 注入：
 * 界面保存的密钥经 {@link SecretStore} AES-GCM 加密后保存在本地独立文件，
 * 环境变量（DASHSCOPE_API_KEY / APM_FIX_GIT_TOKEN / APM_AGENTSCOPE_REDIS_PASSWORD）优先级更高。
 * ai.agentscope.redisHost/Port/Database 非空时覆盖服务端共享 spring.data.redis。
 */
public class SystemConfigEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SOURCE_NAME = "systemConfigJson";

    @Override
    public int getOrder() {
        // 在 ConfigDataEnvironmentPostProcessor (HIGHEST_PRECEDENCE + 10) 之后执行
        return Ordered.HIGHEST_PRECEDENCE + 20;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        File file = SystemConfigPaths.resolveConfigFile();
        if (file == null || !file.isFile()) {
            return;
        }
        try {
            JsonNode root = MAPPER.readTree(file);
            if (root == null || !root.isObject()) {
                return;
            }

            Map<String, Object> props = new LinkedHashMap<>();

            JsonNode ai = root.path("ai");
            JsonNode autonomy = ai.path("autonomy");
            String stage = autonomy.path("stage").asText("");
            boolean hasStage = !stage.isEmpty();
            boolean aiStageEnabled = !"off".equals(stage);
            boolean fixStageEnabled = "confirm-fix".equals(stage) || "auto-fix".equals(stage) || "autonomous".equals(stage);
            if (hasStage) {
                props.put("apm.ai.enabled", String.valueOf(aiStageEnabled));
            } else {
                putScalar(props, "apm.ai.enabled", ai.get("enabled"));
            }
            putScalar(props, "apm.ai.llm.endpoint", ai.get("endpoint"));
            putScalar(props, "apm.ai.engine", ai.get("engine"));
            JsonNode agentscope = ai.path("agentscope");
            putScalar(props, "apm.ai.agentscope.stateStore", agentscope.get("stateStore"));
            putScalar(props, "apm.ai.agentscope.stateStorePath", agentscope.get("stateStorePath"));
            putScalar(props, "apm.ai.agentscope.redisHost", agentscope.get("redisHost"));
            putScalar(props, "apm.ai.agentscope.redisPort", agentscope.get("redisPort"));
            putScalar(props, "apm.ai.agentscope.redisDatabase", agentscope.get("redisDatabase"));
            putScalar(props, "apm.ai.agentscope.sandbox", agentscope.get("sandbox"));
            putScalar(props, "apm.ai.agentscope.sandboxImage", agentscope.get("sandboxImage"));
            // ai.agentscope.redis* 作为服务端共享 spring.data.redis 的可选覆盖；留空/0 使用共享配置
            JsonNode redisHost = agentscope.get("redisHost");
            if (redisHost != null && redisHost.isTextual() && notEmpty(redisHost.asText())) {
                props.put("spring.data.redis.host", redisHost.asText());
            }
            JsonNode redisPort = agentscope.get("redisPort");
            if (redisPort != null && redisPort.isNumber() && redisPort.asInt() > 0) {
                props.put("spring.data.redis.port", String.valueOf(redisPort.asInt()));
            }
            JsonNode redisDatabase = agentscope.get("redisDatabase");
            if (redisDatabase != null && redisDatabase.isNumber() && redisDatabase.asInt() > 0) {
                props.put("spring.data.redis.database", String.valueOf(redisDatabase.asInt()));
            }
            // apiKey 不读取 JSON：来自加密密钥文件或环境变量 / application.yml
            putScalar(props, "apm.ai.llm.model", ai.get("model"));
            putScalar(props, "apm.ai.llm.timeoutMs", ai.get("timeoutMs"));
            putScalar(props, "apm.ai.llm.maxTokens", ai.get("maxTokens"));
            putScalar(props, "apm.ai.llm.temperature", ai.get("temperature"));
            putScalar(props, "apm.ai.llm.topP", ai.get("topP"));
            putScalar(props, "apm.ai.llm.topK", ai.get("topK"));
            putScalar(props, "apm.ai.llm.frequencyPenalty", ai.get("frequencyPenalty"));
            putScalar(props, "apm.ai.llm.presencePenalty", ai.get("presencePenalty"));
            putScalar(props, "apm.ai.llm.stop", ai.get("stop"));
            putScalar(props, "apm.ai.llm.seed", ai.get("seed"));
            putScalar(props, "apm.ai.llm.extraBody", ai.get("extraBody"));
            JsonNode cache = ai.path("cache");
            putScalar(props, "apm.ai.cache.enabled", cache.get("enabled"));
            putScalar(props, "apm.ai.cache.maxEntries", cache.get("maxEntries"));
            putScalar(props, "apm.ai.cache.ttlMinutes", cache.get("ttlMinutes"));
            JsonNode analysis = ai.path("analysis");
            putScalar(props, "apm.ai.analysis.maxLogsPerRequest", analysis.get("maxLogsPerRequest"));
            putScalar(props, "apm.ai.analysis.windowMs", analysis.get("windowMs"));
            putScalar(props, "apm.ai.analysis.minErrorCount", analysis.get("minErrorCount"));
            JsonNode agent = analysis.path("agent");
            if (hasStage) {
                props.put("apm.ai.analysis.agent.enabled", String.valueOf(aiStageEnabled));
            } else {
                putScalar(props, "apm.ai.analysis.agent.enabled", agent.get("enabled"));
            }
            putScalar(props, "apm.ai.analysis.agent.maxSteps", agent.get("maxSteps"));
            putScalar(props, "apm.ai.analysis.agent.maxToolCallsPerStep", agent.get("maxToolCallsPerStep"));
            putScalar(props, "apm.ai.analysis.agent.maxToolResultChars", agent.get("maxToolResultChars"));
            putScalar(props, "apm.ai.analysis.agent.maxDurationMs", agent.get("maxDurationMs"));
            putScalar(props, "apm.ai.autonomy.stage", autonomy.get("stage"));

            JsonNode ttl = root.path("ttl");
            putScalar(props, "apm.ttl.enabled", ttl.get("enabled"));
            putScalar(props, "apm.ttl.retentionDays", ttl.get("retentionDays"));
            putScalar(props, "apm.ttl.cleanupIntervalHours", ttl.get("cleanupIntervalHours"));

            JsonNode arthas = root.path("arthas");
            putScalar(props, "apm.diagnose.enabled", arthas.get("enabled"));
            putScalar(props, "apm.diagnose.base-url", arthas.get("baseUrl"));
            putScalar(props, "apm.diagnose.exec-timeout-ms", arthas.get("execTimeoutMs"));
            putScalar(props, "apm.diagnose.auto-enabled", arthas.get("autoEnabled"));
            putScalar(props, "apm.diagnose.slow-threshold-ms", arthas.get("slowThresholdMs"));
            putScalar(props, "apm.diagnose.error-auto-diagnose", arthas.get("errorAutoDiagnose"));
            putScalar(props, "apm.diagnose.auto-rate-limit-per-minute", arthas.get("autoRateLimitPerMinute"));
            putScalar(props, "apm.diagnose.manual-rate-limit-per-minute", arthas.get("manualRateLimitPerMinute"));
            putScalar(props, "apm.diagnose.max-results", arthas.get("maxResults"));

            JsonNode fix = root.path("fix");
            if (hasStage) {
                props.put("apm.fix.enabled", String.valueOf(fixStageEnabled));
            } else {
                putScalar(props, "apm.fix.enabled", fix.get("enabled"));
            }
            putScalar(props, "apm.fix.git.repo-url", fix.get("repoUrl"));
            // token 不读取 JSON：来自加密密钥文件或环境变量 / application.yml
            putScalar(props, "apm.fix.git.default-branch", fix.get("defaultBranch"));
            putScalar(props, "apm.fix.push.branch-prefix", fix.get("branchPrefix"));
            putScalar(props, "apm.fix.push.create-branch", fix.get("createBranch"));
            putScalar(props, "apm.fix.build.enabled", fix.get("buildEnabled"));
            putScalar(props, "apm.fix.build.command", fix.get("buildCommand"));
            putScalar(props, "apm.fix.build.timeout-ms", fix.get("buildTimeoutMs"));
            putScalar(props, "apm.fix.agent.max-tokens", fix.get("maxTokens"));
            putScalar(props, "apm.fix.agent.temperature", fix.get("temperature"));

            // 界面保存的密钥（AES-GCM 加密存储）；环境变量优先，环境变量存在时不注入
            Map<String, String> storedSecrets = SecretStore.load(file);
            String storedAiKey = storedSecrets.get("ai.apiKey");
            if (notEmpty(storedAiKey) && !hasEnv(environment, "DASHSCOPE_API_KEY")) {
                props.put("apm.ai.llm.apiKey", storedAiKey);
            }
            String storedFixToken = storedSecrets.get("fix.token");
            if (notEmpty(storedFixToken) && !hasEnv(environment, "APM_FIX_GIT_TOKEN")) {
                props.put("apm.fix.git.token", storedFixToken);
            }
            String storedRedisPassword = storedSecrets.get("ai.agentscope.redisPassword");
            if (notEmpty(storedRedisPassword)
                    && !hasEnv(environment, "APM_AGENTSCOPE_REDIS_PASSWORD")
                    && !hasEnv(environment, "APM_REDIS_PASSWORD")) {
                props.put("apm.ai.agentscope.redisPassword", storedRedisPassword);
                props.put("spring.data.redis.password", storedRedisPassword);
            }

            if (props.isEmpty()) {
                return;
            }

            MutablePropertySources sources = environment.getPropertySources();
            if (sources.contains(SOURCE_NAME)) {
                return;
            }
            insertAfterSystemSources(sources, new MapPropertySource(SOURCE_NAME, props));
        } catch (Exception e) {
            // EnvironmentPostProcessor 阶段日志系统尚未完全初始化
            System.err.println("[SystemConfig] Failed to load " + file.getAbsolutePath() + ": " + e.getMessage());
        }
    }

    private static boolean notEmpty(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static boolean hasEnv(ConfigurableEnvironment environment, String name) {
        return notEmpty(environment.getProperty(name)) || notEmpty(System.getenv(name));
    }

    private static void putScalar(Map<String, Object> props, String key, JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return;
        }
        if (node.isTextual()) {
            String v = node.asText();
            if (!v.isEmpty()) {
                props.put(key, v);
            }
        } else if (node.isBoolean()) {
            props.put(key, String.valueOf(node.asBoolean()));
        } else if (node.isNumber()) {
            props.put(key, node.asText());
        }
    }

    /**
     * 把配置源插入到系统属性/环境变量之后、application.yml 之前。
     * 以最后一个系统配置源为锚点，避免把 JSON 配置误插到 systemProperties 之前。
     */
    private static void insertAfterSystemSources(MutablePropertySources sources, PropertySource<?> source) {
        String anchor = null;
        for (PropertySource<?> ps : sources) {
            if (isSystemSource(ps.getName())) {
                anchor = ps.getName();
            }
        }
        if (anchor != null) {
            sources.addAfter(anchor, source);
            return;
        }
        sources.addLast(source);
    }

    private static boolean isSystemSource(String name) {
        return "systemProperties".equals(name)
                || "systemEnvironment".equals(name)
                || "commandLineArgs".equals(name)
                || "servletConfigInitParams".equals(name)
                || "servletContextInitParams".equals(name)
                || "jndiProperties".equals(name)
                || "random".equals(name);
    }
}
