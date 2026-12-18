package com.apm.server.ai;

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
        List<ChatMessage> history = new ArrayList<>();
        history.add(new ChatMessage("user", userMessage == null ? "" : userMessage));
        return chat(systemPrompt, history);
    }

    /**
     * Send a multi-turn chat completion request (system prompt + conversation history).
     * Used by the bounded analysis agent to carry tool observations across turns.
     */
    public String chat(String systemPrompt, List<ChatMessage> history) {
        try {
            ObjectNode body = mapper.createObjectNode();
            body.put("model", config.getModel());
            body.put("temperature", config.getTemperature());
            body.put("max_tokens", config.getMaxTokens());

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
            String content = choices.get(0).get("message").get("content").asText();
            log.debug("[LLM] Response length={}", content.length());
            return content;

        } catch (LlmException e) {
            throw e;
        } catch (Exception e) {
            throw new LlmException("LLM request failed: " + e.getMessage(), e);
        }
    }

    private void addMessage(ArrayNode messages, String role, String content) {
        ObjectNode node = messages.addObject();
        node.put("role", role == null ? "user" : role);
        node.put("content", content == null ? "" : content);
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
