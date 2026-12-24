package com.apm.server.agentscope;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 构造 AgentScope OpenAI 兼容模型与生成参数。
 *
 * <p>由 apm-server-ai 从 AiProperties.Llm、apm-server-fix 从 FixProperties 映射为
 * {@link AgentScopeModelOptions} 后调用，共享模块不反向依赖调用方配置类。</p>
 */
public class AgentScopeModelFactory {

    private static final Logger log = LoggerFactory.getLogger(AgentScopeModelFactory.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 核心请求字段不允许被 extraBody 覆盖。 */
    private static final Set<String> CORE_FIELDS = Set.of(
            "model", "messages", "temperature", "max_tokens", "max_completion_tokens",
            "top_p", "top_k", "frequency_penalty", "presence_penalty", "seed",
            "stop", "stream", "tools", "tool_choice");

    /**
     * 构造非流式 OpenAI Chat 模型。AgentScope 事件流与模型是否流式无关。
     *
     * <p>endpoint 的语义与现有 LlmClient 一致：完整 chat completions URL，例如
     * {@code https://host/compatible-mode/v1/chat/completions}。若以 /chat/completions
     * 结尾则去掉该后缀作为 baseUrl，endpointPath 使用 AgentScope 默认值；
     * 否则直接把 endpoint 作为 baseUrl。OpenAIClient 会在 baseUrl 已含 /vN 时
     * 自动避免重复拼接 /v1。</p>
     */
    public OpenAIChatModel createChatModel(AgentScopeModelOptions options) {
        if (options == null) {
            throw new AgentScopeException("model options must not be null");
        }
        String endpoint = trim(options.getEndpoint());
        String modelName = trim(options.getModel());
        if (endpoint.isEmpty()) {
            throw new AgentScopeException("model endpoint is not configured");
        }
        if (modelName.isEmpty()) {
            throw new AgentScopeException("model name is not configured");
        }
        String baseUrl = endpoint;
        if (baseUrl.toLowerCase().endsWith("/chat/completions")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - "/chat/completions".length());
        }
        if (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }

        OpenAIChatModel.Builder builder = OpenAIChatModel.builder()
                .apiKey(options.getApiKey() == null ? "" : options.getApiKey())
                .modelName(modelName)
                .baseUrl(baseUrl)
                .stream(false)
                .generateOptions(createGenerateOptions(options));
        return builder.build();
    }

    /**
     * 映射生成参数。默认值（topP=1.0、惩罚=0、topK=0、stop 空、seed null）不发送，
     * 与现有 LlmClient 行为保持一致。
     */
    public GenerateOptions createGenerateOptions(AgentScopeModelOptions options) {
        GenerateOptions.Builder builder = GenerateOptions.builder()
                .temperature(options.getTemperature())
                .maxTokens(Math.max(1, options.getMaxTokens()));
        if (options.getTopP() > 0.0 && options.getTopP() != 1.0) {
            builder.topP(options.getTopP());
        }
        if (options.getFrequencyPenalty() != 0.0) {
            builder.frequencyPenalty(options.getFrequencyPenalty());
        }
        if (options.getPresencePenalty() != 0.0) {
            builder.presencePenalty(options.getPresencePenalty());
        }
        if (options.getSeed() != null) {
            builder.seed(options.getSeed().longValue());
        }
        if (options.getTopK() > 0) {
            builder.additionalBodyParam("top_k", options.getTopK());
        }
        List<String> stop = parseStop(options.getStop());
        if (!stop.isEmpty()) {
            builder.additionalBodyParam("stop", stop);
        }
        Map<String, Object> extra = parseExtraBody(options.getExtraBody());
        for (Map.Entry<String, Object> entry : extra.entrySet()) {
            if (!CORE_FIELDS.contains(entry.getKey())) {
                builder.additionalBodyParam(entry.getKey(), entry.getValue());
            }
        }
        return builder.build();
    }

    /** 单次模型/工具执行超时；外层再设置整轮 maxDurationMs。 */
    public ExecutionConfig createExecutionConfig(int timeoutMs) {
        long timeout = Math.max(1000L, Math.min(600000L, timeoutMs));
        return ExecutionConfig.builder()
                .timeout(Duration.ofMillis(timeout))
                .maxAttempts(1)
                .build();
    }

    private static List<String> parseStop(String raw) {
        List<String> stops = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            return stops;
        }
        for (String part : raw.split("[,\\n]")) {
            String value = part.trim();
            if (!value.isEmpty()) {
                stops.add(value);
            }
        }
        return stops;
    }

    private static Map<String, Object> parseExtraBody(String raw) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (raw == null || raw.trim().isEmpty()) {
            return result;
        }
        try {
            JsonNode node = MAPPER.readTree(raw);
            if (node != null && node.isObject()) {
                node.properties().forEach(entry ->
                        result.put(entry.getKey(), MAPPER.convertValue(entry.getValue(), Object.class)));
            } else {
                log.warn("[AgentScope] Ignoring extraBody because it is not a JSON object");
            }
        } catch (Exception e) {
            log.warn("[AgentScope] Ignoring invalid extraBody JSON: {}", e.getMessage());
        }
        return result;
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
