package com.apm.server.ai;

import com.apm.server.ai.dto.TokenUsage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * OpenAI-compatible LLM HTTP client.
 * Supports any API that follows the OpenAI Chat Completions format:
 * POST /v1/chat/completions  { model, messages, temperature, max_tokens }
 */
public class LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);

    private final AiProperties.Llm config;
    private final HttpClient httpClient;
    private final ObjectMapper mapper;

    public LlmClient(AiProperties.Llm config) {
        this.config = config;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(config.getTimeoutMs()))
                .build();
        this.mapper = new ObjectMapper();
    }

    /**
     * Send a chat completion request.
     *
     * @param systemPrompt system message
     * @param userMessage  user message
     * @return assistant content
     * @throws LlmException on API errors
     */
    public String chat(String systemPrompt, String userMessage) {
        return chatWithUsage(systemPrompt, userMessage).getContent();
    }

    /**
     * Single user message chat returning token usage as well.
     */
    public ChatResult chatWithUsage(String systemPrompt, String userMessage) {
        List<ChatMessage> history = new ArrayList<>();
        history.add(new ChatMessage("user", userMessage == null ? "" : userMessage));
        return chatWithUsage(systemPrompt, history);
    }

    /**
     * Send a multi-turn chat completion request (system prompt + conversation history).
     * Used by the bounded analysis agent to carry tool observations across turns.
     */
    public String chat(String systemPrompt, List<ChatMessage> history) {
        return chatWithUsage(systemPrompt, history).getContent();
    }

    /**
     * Same as {@link #chat(String, List)} but also returns the token usage reported by the provider.
     */
    public ChatResult chatWithUsage(String systemPrompt, List<ChatMessage> history) {
        try {
            ObjectNode body = mapper.createObjectNode();
            body.put("model", config.getModel());
            body.put("temperature", config.getTemperature());
            body.put("max_tokens", config.getMaxTokens());
            if (config.getTopP() >= 0 && config.getTopP() < 1.0) {
                body.put("top_p", config.getTopP());
            }
            if (config.getTopK() > 0) {
                body.put("top_k", config.getTopK());
            }
            if (config.getFrequencyPenalty() != 0.0) {
                body.put("frequency_penalty", config.getFrequencyPenalty());
            }
            if (config.getPresencePenalty() != 0.0) {
                body.put("presence_penalty", config.getPresencePenalty());
            }
            List<String> stops = parseStop(config.getStop());
            if (!stops.isEmpty()) {
                ArrayNode stopNode = body.putArray("stop");
                for (String s : stops) {
                    stopNode.add(s);
                }
            }
            if (config.getSeed() != null) {
                body.put("seed", config.getSeed());
            }
            applyExtraBody(body, config.getExtraBody());

            ArrayNode messages = body.putArray("messages");
            if (systemPrompt != null && !systemPrompt.isEmpty()) {
                addMessage(messages, "system", systemPrompt);
            }
            if (history != null) {
                for (ChatMessage msg : history) {
                    if (msg != null) {
                        addMessage(messages, msg.getRole(), msg.getContent());
                    }
                }
            }

            String json = mapper.writeValueAsString(body);
            log.debug("[LLM] Request to {} model={} messages={}", config.getEndpoint(), config.getModel(), messages.size());

            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(config.getEndpoint()))
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofMillis(config.getTimeoutMs()));

            // Support Authorization header (skip if apiKey is empty — e.g. Ollama local)
            if (config.getApiKey() != null && !config.getApiKey().isEmpty()) {
                reqBuilder.header("Authorization", "Bearer " + config.getApiKey());
            }

            HttpRequest request = reqBuilder
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                log.error("[LLM] API error status={} body={}", response.statusCode(), response.body());
                throw new LlmException("LLM API returned status " + response.statusCode() + ": " + response.body());
            }

            JsonNode root = mapper.readTree(response.body());
            JsonNode choices = root.get("choices");
            if (choices == null || choices.isEmpty()) {
                throw new LlmException("LLM returned no choices");
            }
            JsonNode choice = choices.get(0);
            if (choice == null || !choice.isObject()) {
                throw new LlmException("LLM returned empty choice");
            }
            JsonNode message = choice.get("message");
            JsonNode contentNode = message != null ? message.get("content") : null;
            String content = contentNode != null && !contentNode.isNull() ? contentNode.asText() : "";
            TokenUsage usage = parseUsage(root.get("usage"));
            usage.setCalls(1);
            if (content.isEmpty()) {
                log.warn("[LLM] Response content is empty: finish_reason={} usage={}",
                        choice.path("finish_reason").asText(""),
                        usage.getTotalTokens());
            }
            log.debug("[LLM] Response length={} tokens(prompt={}, completion={}, total={}, cached={})",
                    content.length(), usage.getPromptTokens(), usage.getCompletionTokens(),
                    usage.getTotalTokens(), usage.getCachedTokens());
            return new ChatResult(content, usage, config.getModel());

        } catch (LlmException e) {
            throw e;
        } catch (Exception e) {
            throw new LlmException("LLM request failed: " + e.getMessage(), e);
        }
    }

    /**
     * Parse OpenAI-compatible usage object, including common prompt-cache hit fields.
     */
    private TokenUsage parseUsage(JsonNode usage) {
        if (usage == null || !usage.isObject()) {
            return TokenUsage.zero();
        }
        long prompt = firstLong(usage, "prompt_tokens", "input_tokens");
        long completion = firstLong(usage, "completion_tokens", "output_tokens");
        long total = firstLong(usage, "total_tokens");
        if (total <= 0 && (prompt > 0 || completion > 0)) {
            total = prompt + completion;
        }
        long cached = firstLong(usage, "cached_tokens", "prompt_cache_hit_tokens", "cache_read_input_tokens");
        JsonNode promptDetails = usage.get("prompt_tokens_details");
        if (promptDetails != null && promptDetails.isObject()) {
            long value = firstLong(promptDetails, "cached_tokens");
            if (value > 0) {
                cached = value;
            }
        }
        JsonNode inputDetails = usage.get("input_tokens_details");
        if (inputDetails != null && inputDetails.isObject()) {
            long value = firstLong(inputDetails, "cached_tokens");
            if (value > 0) {
                cached = value;
            }
        }
        // Some gateways nest cache fields directly under usage
        if (cached <= 0) {
            cached = firstLong(usage, "cache_hit_tokens", "prompt_cache_hit_tokens");
        }
        return new TokenUsage(prompt, completion, total, Math.max(0, cached));
    }

    private static long firstLong(JsonNode node, String... names) {
        for (String name : names) {
            JsonNode value = node.get(name);
            if (value != null && value.isNumber()) {
                return value.asLong();
            }
        }
        return 0;
    }

    /**
     * Chat completion content plus token usage.
     */
    public static class ChatResult {
        private final String content;
        private final TokenUsage usage;
        private final String model;

        public ChatResult(String content, TokenUsage usage, String model) {
            this.content = content;
            this.usage = usage;
            this.model = model;
        }

        public String getContent() { return content; }
        public TokenUsage getUsage() { return usage; }
        public String getModel() { return model; }
    }

    private void addMessage(ArrayNode messages, String role, String content) {
        ObjectNode node = messages.addObject();
        node.put("role", role == null ? "user" : role);
        node.put("content", content == null ? "" : content);
    }

    private static final List<String> RESERVED_BODY_FIELDS = java.util.Arrays.asList(
            "model", "messages", "temperature", "max_tokens",
            "top_p", "top_k", "frequency_penalty", "presence_penalty", "stop", "seed", "stream");

    private List<String> parseStop(String raw) {
        List<String> result = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            return result;
        }
        String[] parts = raw.split("[\\r\\n,]+");
        for (String part : parts) {
            String value = part.trim();
            if (!value.isEmpty() && result.size() < 4) {
                result.add(value);
            }
        }
        return result;
    }

    private void applyExtraBody(ObjectNode body, String extraBody) {
        if (extraBody == null || extraBody.trim().isEmpty()) {
            return;
        }
        try {
            JsonNode extra = mapper.readTree(extraBody);
            if (extra == null || !extra.isObject()) {
                log.warn("[LLM] extraBody must be a JSON object, ignored");
                return;
            }
            java.util.Iterator<String> names = extra.fieldNames();
            while (names.hasNext()) {
                String name = names.next();
                if (!RESERVED_BODY_FIELDS.contains(name)) {
                    body.set(name, extra.get(name));
                }
            }
        } catch (Exception e) {
            log.warn("[LLM] Invalid extraBody JSON ignored: {}", e.getMessage());
        }
    }

    /**
     * One message in a chat completion conversation.
     */
    public static class ChatMessage {
        private final String role;
        private final String content;

        public ChatMessage(String role, String content) {
            this.role = role;
            this.content = content;
        }

        public String getRole() { return role; }
        public String getContent() { return content; }
    }

    /**
     * Convenience: chat with single user message (no system prompt).
     */
    public String chat(String userMessage) {
        return chat(null, userMessage);
    }

    /**
     * Test LLM connectivity. Returns true if the API responds.
     */
    public boolean testConnection() {
        try {
            String result = chat("Reply with exactly: OK");
            return result != null && !result.isEmpty();
        } catch (Exception e) {
            log.warn("[LLM] Connection test failed: {}", e.getMessage());
            return false;
        }
    }
}
