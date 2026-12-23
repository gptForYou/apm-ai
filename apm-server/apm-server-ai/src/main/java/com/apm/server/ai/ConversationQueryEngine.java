package com.apm.server.ai;

import com.apm.common.model.LogDTO;
import com.apm.common.model.SpanDTO;
import com.apm.common.model.TraceDTO;
import com.apm.server.ai.dto.ConversationRequest;
import com.apm.server.ai.dto.ConversationResponse;
import com.apm.server.ai.dto.TokenUsage;
import com.apm.server.ai.prompt.PromptTemplates;
import com.apm.server.storage.spi.LogStorage;
import com.apm.server.storage.spi.TraceStorage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * Conversational query engine.
 * Flow: Natural language → LLM translates to structured query → execute against storage → return results + answer
 */
public class ConversationQueryEngine {

    private static final Logger log = LoggerFactory.getLogger(ConversationQueryEngine.class);

    private final TraceStorage traceStorage;
    private final LogStorage logStorage;
    private final LlmClient llmClient;
    private final AiProperties props;
    private final AiResultCache cache;
    private final AiTokenUsageService tokenUsageService;
    private final ObjectMapper mapper;

    public ConversationQueryEngine(TraceStorage traceStorage, LogStorage logStorage,
                                    LlmClient llmClient, AiProperties props, AiResultCache cache,
                                    AiTokenUsageService tokenUsageService) {
        this.traceStorage = traceStorage;
        this.logStorage = logStorage;
        this.llmClient = llmClient;
        this.props = props;
        this.cache = cache;
        this.tokenUsageService = tokenUsageService;
        this.mapper = new ObjectMapper();
    }

    /**
     * Translate natural language to structured query and execute.
     */
    public ConversationResponse query(ConversationRequest request) {
        long startMs = System.currentTimeMillis();
        String question = request.getQuestion();
        if (question == null || question.trim().isEmpty()) {
            ConversationResponse resp = new ConversationResponse();
            resp.setAnswer("Please provide a question. Examples:\n"
                    + "- \"Show me recent errors in demo-app\"\n"
                    + "- \"What are the slowest traces?\"\n"
                    + "- \"Show JVM heap usage for the last hour\"");
            return resp;
        }

        // Check cache — only cache the LLM translation (queryType + params), not data
        String cacheKey = AiResultCache.key("conversation", question, request.getService());
        String cached = props.getCache().isEnabled() ? cache.get(cacheKey) : null;
        boolean cacheHit = cached != null;
        TokenUsage usage = TokenUsage.zero();
        ParsedQuery parsed;
        if (cached != null) {
            parsed = parseQuery(cached);
            // Re-execute query with cached translation (data changes over time)
        } else {
            // 1. Call LLM to translate question to structured query
            String systemPrompt = PromptTemplates.CONVERSATION_QUERY.systemPrompt();

            // Build available services hint for the LLM
            String servicesHint = "";
            try {
                long now = System.currentTimeMillis();
                List<String> services = traceStorage.queryServiceNames(now - 86400000);
                if (!services.isEmpty()) {
                    servicesHint = "Available service names: " + String.join(", ", services)
                            + ". Use the EXACT service name from this list.";
                }
            } catch (Exception ignored) {}

            String userMessage = PromptTemplates.CONVERSATION_QUERY.formatUserMessage(
                    question, request.getService(), servicesHint);
            LlmClient.ChatResult chatResult = llmClient.chatWithUsage(systemPrompt, userMessage);
            String llmResponse = chatResult.getContent();
            usage = chatResult.getUsage();

            // 2. Parse LLM response
            parsed = parseQuery(llmResponse);

            // Cache the LLM translation for future re-use
            if (props.getCache().isEnabled()) {
                cache.put(cacheKey, llmResponse);
            }
        }
        if (parsed.queryType == null) {
            ConversationResponse resp = new ConversationResponse();
            resp.setAnswer("I couldn't determine what to query. Try asking about:\n"
                    + "- Recent errors or slow traces\n"
                    + "- Log messages\n"
                    + "- JVM metrics\n"
                    + "- Service topology");
            resp.setModel(props.getLlm().getModel());
            resp.setCached(cacheHit);
            resp.setTokenUsage(cacheHit ? TokenUsage.zero() : usage);
            tokenUsageService.record("query", props.getLlm().getModel(), resp.getTokenUsage(), cacheHit,
                    System.currentTimeMillis() - startMs, question);
            return resp;
        }

        // 3. Execute the query
        ConversationResponse response = executeQuery(parsed);
        response.setModel(props.getLlm().getModel());
        response.setCached(cacheHit);
        response.setTokenUsage(cacheHit ? TokenUsage.zero() : usage);
        tokenUsageService.record("query", props.getLlm().getModel(), response.getTokenUsage(), cacheHit,
                System.currentTimeMillis() - startMs, question);

        return response;
    }

    private ParsedQuery parseQuery(String llmResponse) {
        ParsedQuery parsed = new ParsedQuery();
        try {
            String json = llmResponse.trim();
            if (json.startsWith("```")) {
                json = json.replaceAll("^```(?:json)?\\s*", "").replaceAll("```\\s*$", "");
            }
            JsonNode root = mapper.readTree(json);

            if (root.has("queryType")) parsed.queryType = root.get("queryType").asText();
            if (root.has("answer")) parsed.answer = root.get("answer").asText();
            if (root.has("params")) {
                JsonNode params = root.get("params");
                if (params.has("service")) parsed.service = params.get("service").asText(null);
                if (params.has("start")) parsed.start = params.get("start").asText(null);
                if (params.has("end")) parsed.end = params.get("end").asText(null);
                if (params.has("level")) parsed.level = params.get("level").asText(null);
                if (params.has("content")) parsed.content = params.get("content").asText(null);
                if (params.has("traceId")) parsed.traceId = params.get("traceId").asText(null);
                if (params.has("status")) parsed.status = params.get("status").asText(null);
                if (params.has("endpoint")) parsed.endpoint = params.get("endpoint").asText(null);
                if (params.has("minDuration")) parsed.minDuration = params.get("minDuration").asText(null);
                if (params.has("maxDuration")) parsed.maxDuration = params.get("maxDuration").asText(null);
                if (params.has("name")) parsed.metricName = params.get("name").asText(null);
            }
        } catch (Exception e) {
            log.warn("[AI] Failed to parse conversation query response: {}", e.getMessage());
        }
        return parsed;
    }

    private ConversationResponse executeQuery(ParsedQuery parsed) {
        ConversationResponse resp = new ConversationResponse();
        resp.setQueryType(parsed.queryType);
        resp.setAnswer(parsed.answer);

        long now = System.currentTimeMillis();
        long start = now - 3600000; // default 1h
        long end = now;

        // Parse time parameters
        start = parseTime(parsed.start, start, now);
        end = parseTime(parsed.end, end, now);

        Map<String, Object> queryParams = new LinkedHashMap<>();
        queryParams.put("start", start);
        queryParams.put("end", end);
        if (parsed.service != null) queryParams.put("service", parsed.service);
        if (parsed.level != null) queryParams.put("level", parsed.level);
        if (parsed.content != null) queryParams.put("content", parsed.content);
        if (parsed.traceId != null) queryParams.put("traceId", parsed.traceId);
        resp.setQueryParams(queryParams);

        switch (parsed.queryType) {
            case "traces":
                executeTraceQuery(parsed, start, end, resp);
                break;
            case "logs":
                executeLogQuery(parsed, start, end, resp);
                break;
            case "database":
                executeDatabaseQuery(parsed, start, end, resp);
                break;
            case "topology":
                resp.setAnswer(parsed.answer != null ? parsed.answer : "Topology data retrieved.");
                break;
            case "diagnose":
                resp.setAnswer(parsed.answer != null ? parsed.answer : "Diagnose records retrieved.");
                break;
            default:
                resp.setAnswer(parsed.answer != null ? parsed.answer
                        : "Query type '" + parsed.queryType + "' is not yet supported.");
                break;
        }

        return resp;
    }

    private void executeTraceQuery(ParsedQuery parsed, long start, long end, ConversationResponse resp) {
        try {
            Boolean errorFilter = null;
            if ("error".equalsIgnoreCase(parsed.status)) errorFilter = true;
            else if ("ok".equalsIgnoreCase(parsed.status)) errorFilter = false;

            long minDur = 0, maxDur = 0;
            if (parsed.minDuration != null) { try { minDur = Long.parseLong(parsed.minDuration); } catch (NumberFormatException ignored) {} }
            if (parsed.maxDuration != null) { try { maxDur = Long.parseLong(parsed.maxDuration); } catch (NumberFormatException ignored) {} }

            List<TraceDTO> traces;
            if (parsed.service != null && !parsed.service.isEmpty()) {
                traces = traceStorage.queryTraces(parsed.service, start, end, 20, 0,
                        parsed.traceId, parsed.endpoint, errorFilter, minDur, maxDur, "start_time", "desc");
            } else {
                traces = traceStorage.queryAllTraces(start, end, 20, 0,
                        parsed.traceId, parsed.endpoint, errorFilter, minDur, maxDur, "start_time", "desc");
            }

            List<Map<String, Object>> data = new ArrayList<>();
            for (TraceDTO t : traces) {
                Map<String, Object> map = new LinkedHashMap<>();
                map.put("traceId", t.getTraceId());
                map.put("serviceName", t.getServiceName());
                map.put("endpoint", t.getEndpoint());
                map.put("duration", t.getDuration());
                map.put("status", t.isError() ? "ERROR" : "OK");
                map.put("startTime", t.getStartTime());
                data.add(map);
            }
            resp.setData(data);
            resp.setTotal(data.size());
        } catch (Exception e) {
            log.warn("[AI] Trace query failed: {}", e.getMessage());
            resp.setAnswer("Failed to execute trace query: " + e.getMessage());
        }
    }

    private void executeLogQuery(ParsedQuery parsed, long start, long end, ConversationResponse resp) {
        try {
            List<LogDTO> logs = logStorage.queryLogs(start, end, parsed.service, parsed.level,
                    parsed.traceId, parsed.content, 50, 0);

            List<Map<String, Object>> data = new ArrayList<>();
            for (LogDTO l : logs) {
                Map<String, Object> map = new LinkedHashMap<>();
                map.put("level", l.getLevel());
                map.put("service", l.getServiceName());
                map.put("message", l.getMessage());
                map.put("traceId", l.getTraceId());
                map.put("timestamp", l.getTimestamp());
                data.add(map);
            }
            resp.setData(data);
            resp.setTotal(data.size());
        } catch (Exception e) {
            log.warn("[AI] Log query failed: {}", e.getMessage());
            resp.setAnswer("Failed to execute log query: " + e.getMessage());
        }
    }

    private void executeDatabaseQuery(ParsedQuery parsed, long start, long end, ConversationResponse resp) {
        try {
            int limit = 200 * 200;
            List<SpanDTO> spans = traceStorage.queryDatabaseSpans(start, end, parsed.service, limit);

            // Aggregate by normalized SQL statement
            Map<String, Map<String, Object>> agg = new LinkedHashMap<>();
            for (SpanDTO span : spans) {
                Map<String, String> tags = span.getTags() == null ? new HashMap<>() : span.getTags();
                String dbType = tags.getOrDefault("db.type", "");
                String dbInstance = tags.getOrDefault("db.instance", "");
                String rawSql = tags.getOrDefault("db.statement.sql", tags.getOrDefault("db.statement", ""));
                if (rawSql == null || rawSql.trim().isEmpty()) continue;

                String normalized = rawSql.trim().toLowerCase()
                        .replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("--[^\\r\\n]*", " ")
                        .replaceAll("'[^']*'", "?").replaceAll("\\b\\d+\\b", "?")
                        .replaceAll("\\s+", " ").trim();
                String key = dbType + "|" + dbInstance + "|" + normalized;

                Map<String, Object> entry = agg.computeIfAbsent(key, k -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("dbType", dbType);
                    m.put("dbInstance", dbInstance);
                    m.put("sql", rawSql.length() > 300 ? rawSql.substring(0, 300) : rawSql);
                    m.put("count", 0L);
                    m.put("totalDuration", 0L);
                    m.put("maxDuration", 0L);
                    m.put("errorCount", 0L);
                    return m;
                });

                long dur = Math.max(0, span.getEndTime() - span.getStartTime());
                entry.put("count", (Long) entry.get("count") + 1);
                entry.put("totalDuration", (Long) entry.get("totalDuration") + dur);
                entry.put("maxDuration", Math.max((Long) entry.get("maxDuration"), dur));
                if (span.isError()) {
                    entry.put("errorCount", (Long) entry.get("errorCount") + 1);
                }
            }

            // Calculate avgDuration and sort by maxDuration desc
            List<Map<String, Object>> data = new ArrayList<>(agg.values());
            for (Map<String, Object> m : data) {
                long count = (Long) m.get("count");
                m.put("avgDuration", count > 0 ? Math.round((Long) m.get("totalDuration") * 100.0 / count) / 100.0 : 0);
            }
            data.sort((a, b) -> Long.compare((Long) b.get("maxDuration"), (Long) a.get("maxDuration")));

            resp.setData(data);
            resp.setTotal(data.size());
        } catch (Exception e) {
            log.warn("[AI] Database query failed: {}", e.getMessage());
            resp.setAnswer("Failed to execute database query: " + e.getMessage());
        }
    }

    /**
     * Parse time parameter: epoch millis, or relative like "1h", "24h", "7d".
     */
    private long parseTime(String value, long defaultValue, long now) {
        if (value == null || value.isEmpty()) return defaultValue;
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {}
        // Relative time parsing
        String v = value.trim().toLowerCase();
        try {
            if (v.endsWith("h")) {
                long hours = Long.parseLong(v.substring(0, v.length() - 1));
                return now - hours * 3600000;
            } else if (v.endsWith("d")) {
                long days = Long.parseLong(v.substring(0, v.length() - 1));
                return now - days * 86400000;
            } else if (v.endsWith("m")) {
                long minutes = Long.parseLong(v.substring(0, v.length() - 1));
                return now - minutes * 60000;
            }
        } catch (NumberFormatException ignored) {}
        return defaultValue;
    }

    private ConversationResponse parseResponse(String llmResponse) {
        ConversationResponse resp = new ConversationResponse();
        resp.setModel(props.getLlm().getModel());
        try {
            String json = llmResponse.trim();
            if (json.startsWith("```")) {
                json = json.replaceAll("^```(?:json)?\\s*", "").replaceAll("```\\s*$", "");
            }
            JsonNode root = mapper.readTree(json);
            if (root.has("queryType")) resp.setQueryType(root.get("queryType").asText());
            if (root.has("answer")) resp.setAnswer(root.get("answer").asText());
        } catch (Exception e) {
            resp.setAnswer(llmResponse);
        }
        return resp;
    }

    private static class ParsedQuery {
        String queryType;
        String answer;
        String service, start, end, level, content, traceId, status, endpoint, minDuration, maxDuration, metricName;
    }
}
