package com.apm.server.ai;

import com.apm.common.model.LogDTO;
import com.apm.server.ai.dto.AiAnalysisRequest;
import com.apm.server.ai.dto.AiAnalysisResponse;
import com.apm.server.ai.prompt.PromptTemplates;
import com.apm.server.storage.spi.LogStorage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Log anomaly AI analysis engine.
 * Flow: OpenSearch BM25 → cluster similar errors → LLM root cause + fix suggestions
 */
public class LogAnalyzer {

    private static final Logger log = LoggerFactory.getLogger(LogAnalyzer.class);

    private final LogStorage logStorage;
    private final LlmClient llmClient;
    private final AiProperties props;
    private final AiResultCache cache;
    private final ObjectMapper mapper;

    public LogAnalyzer(LogStorage logStorage, LlmClient llmClient, AiProperties props, AiResultCache cache) {
        this.logStorage = logStorage;
        this.llmClient = llmClient;
        this.props = props;
        this.cache = cache;
        this.mapper = new ObjectMapper();
    }

    /**
     * Analyze error logs for a given time window.
     */
    public AiAnalysisResponse analyze(AiAnalysisRequest request) {
        long now = System.currentTimeMillis();
        long start = now - props.getAnalysis().getWindowMs();
        long end = now;

        // Parse custom time range if provided
        if (request.getStartTime() != null) {
            try { start = Long.parseLong(request.getStartTime()); } catch (NumberFormatException ignored) {}
        }
        if (request.getEndTime() != null) {
            try { end = Long.parseLong(request.getEndTime()); } catch (NumberFormatException ignored) {}
        }

        // Check cache
        String cacheKey = AiResultCache.key("analysis",
                request.getService(), String.valueOf(start), String.valueOf(end), request.getKeyword());
        String cached = props.getCache().isEnabled() ? cache.get(cacheKey) : null;
        if (cached != null) {
            AiAnalysisResponse resp = parseResponse(cached);
            resp.setCached(true);
            return resp;
        }

        // 1. Query ERROR + WARN logs from OpenSearch
        List<LogDTO> errorLogs = new ArrayList<>();
        errorLogs.addAll(logStorage.queryLogs(start, end, request.getService(), "ERROR", null,
                request.getKeyword(), props.getAnalysis().getMaxLogsPerRequest(), 0));
        errorLogs.addAll(logStorage.queryLogs(start, end, request.getService(), "WARN", null,
                request.getKeyword(), props.getAnalysis().getMaxLogsPerRequest(), 0));

        if (errorLogs.isEmpty()) {
            AiAnalysisResponse empty = new AiAnalysisResponse();
            empty.setRootCause("No error or warning logs found in the specified time window.");
            empty.setSuggestions(Collections.emptyList());
            empty.setErrorClusters(Collections.emptyList());
            empty.setTotalErrors(0);
            return empty;
        }

        // 2. Cluster similar errors by message hash
        List<AiAnalysisResponse.ErrorCluster> clusters = clusterErrors(errorLogs);

        // 3. Build LLM prompt with log data
        String logsBlock = formatLogsForLlm(errorLogs);
        String systemPrompt = PromptTemplates.LOG_ANALYSIS.systemPrompt();
        String userMessage = PromptTemplates.LOG_ANALYSIS.formatUserMessage(
                request.getService() != null ? request.getService() : "unknown",
                (long) errorLogs.size(),
                logsBlock);

        // 4. Call LLM
        String llmResponse = llmClient.chat(systemPrompt, userMessage);

        // 5. Parse response
        AiAnalysisResponse response = parseResponse(llmResponse);
        response.setTotalErrors(errorLogs.size());
        response.setModel(props.getLlm().getModel());
        response.setErrorClusters(clusters);
        response.setRawResponse(llmResponse);

        // 6. Cache result
        if (props.getCache().isEnabled()) {
            cache.put(cacheKey, llmResponse);
        }

        return response;
    }

    /**
     * Cluster error logs by normalized message (dedup similar errors).
     */
    private List<AiAnalysisResponse.ErrorCluster> clusterErrors(List<LogDTO> logs) {
        Map<String, AiAnalysisResponse.ErrorCluster> clusterMap = new LinkedHashMap<>();

        for (LogDTO logEntry : logs) {
            String normalized = normalizeMessage(logEntry.getMessage());
            AiAnalysisResponse.ErrorCluster cluster = clusterMap.computeIfAbsent(normalized, k -> {
                AiAnalysisResponse.ErrorCluster c = new AiAnalysisResponse.ErrorCluster();
                c.setMessage(logEntry.getMessage());
                c.setCount(0);
                c.setSampleTraceIds(new ArrayList<>());
                c.setLevel(logEntry.getLevel());
                c.setService(logEntry.getServiceName());
                return c;
            });
            cluster.setCount(cluster.getCount() + 1);
            if (cluster.getSampleTraceIds().size() < 3 && logEntry.getTraceId() != null) {
                cluster.getSampleTraceIds().add(logEntry.getTraceId());
            }
        }

        return clusterMap.values().stream()
                .sorted((a, b) -> Integer.compare(b.getCount(), a.getCount()))
                .limit(20)
                .collect(Collectors.toList());
    }

    /**
     * Normalize log message for clustering: strip timestamps, UUIDs, numeric IDs.
     */
    private String normalizeMessage(String message) {
        if (message == null) return "";
        return message
                .replaceAll("\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}:\\d{2}[\\.\\d]*", "<TS>")
                .replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "<UUID>")
                .replaceAll("\\b\\d{5,}\\b", "<ID>")
                .replaceAll("\\s+", " ")
                .trim();
    }

    /**
     * Format logs into a readable block for the LLM.
     */
    private String formatLogsForLlm(List<LogDTO> logs) {
        StringBuilder sb = new StringBuilder();
        int count = Math.min(logs.size(), props.getAnalysis().getMaxLogsPerRequest());
        for (int i = 0; i < count; i++) {
            LogDTO l = logs.get(i);
            sb.append(i + 1).append(". [").append(l.getLevel()).append("] ");
            if (l.getServiceName() != null) sb.append(l.getServiceName()).append(" | ");
            if (l.getTimestamp() > 0) {
                sb.append(new Date(l.getTimestamp()).toString()).append(" | ");
            }
            if (l.getTraceId() != null) sb.append("trace=").append(l.getTraceId()).append(" | ");
            String msg = l.getMessage();
            if (msg != null && msg.length() > 300) msg = msg.substring(0, 300) + "...";
            sb.append(msg != null ? msg : "(no message)");
            sb.append("\n");
            if (l.getStackTrace() != null && !l.getStackTrace().isEmpty()) {
                String stack = l.getStackTrace();
                if (stack.length() > 200) stack = stack.substring(0, 200) + "...";
                sb.append("   Stacktrace: ").append(stack).append("\n");
            }
        }
        if (logs.size() > count) {
            sb.append("... and ").append(logs.size() - count).append(" more logs\n");
        }
        return sb.toString();
    }

    /**
     * Parse LLM JSON response, extracting rootCause and suggestions.
     */
    private AiAnalysisResponse parseResponse(String llmResponse) {
        AiAnalysisResponse resp = new AiAnalysisResponse();
        resp.setRawResponse(llmResponse);
        resp.setModel(props.getLlm().getModel());

        try {
            // Try to extract JSON from response (may be wrapped in markdown code fences)
            String json = llmResponse.trim();
            if (json.startsWith("```")) {
                json = json.replaceAll("^```(?:json)?\\s*", "").replaceAll("```\\s*$", "");
            }
            JsonNode root = mapper.readTree(json);

            if (root.has("rootCause")) {
                resp.setRootCause(root.get("rootCause").asText());
            }
            if (root.has("suggestions")) {
                List<String> suggestions = new ArrayList<>();
                for (JsonNode s : root.get("suggestions")) {
                    suggestions.add(s.asText());
                }
                resp.setSuggestions(suggestions);
            }
            if (root.has("errorClusters")) {
                List<AiAnalysisResponse.ErrorCluster> clusters = new ArrayList<>();
                for (JsonNode c : root.get("errorClusters")) {
                    AiAnalysisResponse.ErrorCluster ec = new AiAnalysisResponse.ErrorCluster();
                    if (c.has("pattern")) ec.setMessage(c.get("pattern").asText());
                    if (c.has("count")) ec.setCount(c.get("count").asInt());
                    if (c.has("example")) ec.setMessage(c.get("example").asText());
                    clusters.add(ec);
                }
                resp.setErrorClusters(clusters);
            }
        } catch (Exception e) {
            log.warn("[AI] Failed to parse LLM JSON response, returning raw text: {}", e.getMessage());
            resp.setRootCause(llmResponse);
            resp.setSuggestions(Collections.singletonList("Please review the raw AI response for details."));
        }

        return resp;
    }
}
