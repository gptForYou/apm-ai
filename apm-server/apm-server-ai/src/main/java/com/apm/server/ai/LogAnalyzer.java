package com.apm.server.ai;

import com.apm.common.model.LogDTO;
import com.apm.server.ai.agent.AnalysisAgent;
import com.apm.server.ai.dto.AiAnalysisRequest;
import com.apm.server.ai.dto.AiAnalysisResponse;
import com.apm.server.ai.dto.TokenUsage;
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
    private final AnalysisAgent analysisAgent;
    private final AiTokenUsageService tokenUsageService;
    private final ObjectMapper mapper;

    public LogAnalyzer(LogStorage logStorage, LlmClient llmClient, AiProperties props,
                       AiResultCache cache, AnalysisAgent analysisAgent,
                       AiTokenUsageService tokenUsageService) {
        this.logStorage = logStorage;
        this.llmClient = llmClient;
        this.props = props;
        this.cache = cache;
        this.analysisAgent = analysisAgent;
        this.tokenUsageService = tokenUsageService;
        this.mapper = new ObjectMapper();
    }

    /**
     * Analyze error logs for a given time window.
     */
    public AiAnalysisResponse analyze(AiAnalysisRequest request) {
        long startMs = System.currentTimeMillis();
        long now = System.currentTimeMillis();
        long windowMs = props.getAnalysis().getWindowMs();
        long start = now - windowMs;
        long end = now;
        boolean customRange = false;

        // Parse custom time range if provided
        if (request.getStartTime() != null && !request.getStartTime().trim().isEmpty()) {
            try {
                start = Long.parseLong(request.getStartTime().trim());
                customRange = true;
            } catch (NumberFormatException ignored) {}
        }
        if (request.getEndTime() != null && !request.getEndTime().trim().isEmpty()) {
            try {
                end = Long.parseLong(request.getEndTime().trim());
                customRange = true;
            } catch (NumberFormatException ignored) {}
        }
        if (!customRange) {
            // 默认滑动窗口按分钟对齐，避免每次请求毫秒不同导致缓存永远无法命中
            end = now - (now % 60_000L);
            start = end - windowMs;
        }

        // Check cache
        String cacheKey = AiResultCache.key("analysis",
                request.getService(), String.valueOf(start), String.valueOf(end), request.getKeyword(),
                String.valueOf(props.getAnalysis().getMaxLogsPerRequest()));
        String cached = props.getCache().isEnabled() ? cache.get(cacheKey) : null;
        if (cached != null) {
            try {
                AiAnalysisResponse resp = mapper.readValue(cached, AiAnalysisResponse.class);
                resp.setCached(true);
                resp.setTokenUsage(TokenUsage.zero());
                String cachedModel = resp.getModel() != null ? resp.getModel() : props.getLlm().getModel();
                resp.setModel(cachedModel);
                tokenUsageService.record("analysis", cachedModel, TokenUsage.zero(), true,
                        System.currentTimeMillis() - startMs, request.getService());
                return resp;
            } catch (Exception e) {
                log.warn("[AI] Ignoring incompatible cached analysis result: {}", e.getMessage());
            }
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
            empty.setModel(props.getLlm().getModel());
            empty.setTokenUsage(TokenUsage.zero());
            tokenUsageService.record("analysis", props.getLlm().getModel(), TokenUsage.zero(), false,
                    System.currentTimeMillis() - startMs, request.getService());
            return empty;
        }

        // 2. Cluster similar errors by message hash
        List<AiAnalysisResponse.ErrorCluster> clusters = clusterErrors(errorLogs);

        // 3. Format logs for LLM
        String logsBlock = formatLogsForLlm(errorLogs);

        // 4. Analyze: bounded read-only agent when enabled, otherwise legacy single-shot call
        AiProperties.Agent agentCfg = props.getAnalysis().getAgent();
        AiAnalysisResponse response;
        if (agentCfg != null && agentCfg.isEnabled() && analysisAgent != null) {
            try {
                response = analysisAgent.analyze(request, errorLogs, clusters, logsBlock, start, end);
            } catch (Exception e) {
                log.warn("[AI] Read-only analysis agent failed, falling back to single-shot analysis: {}",
                        e.getMessage());
                response = analyzeSingleShot(request, errorLogs, clusters, logsBlock);
            }
        } else {
            response = analyzeSingleShot(request, errorLogs, clusters, logsBlock);
        }

        response.setTotalErrors(errorLogs.size());
        response.setErrorClusters(clusters);
        response.setModel(props.getLlm().getModel());
        if (response.getTokenUsage() == null) {
            response.setTokenUsage(TokenUsage.zero());
        }
        tokenUsageService.record("analysis", props.getLlm().getModel(), response.getTokenUsage(), false,
                System.currentTimeMillis() - startMs, request.getService());

        // 5. Cache the complete structured response (including agent steps/evidence)
        if (props.getCache().isEnabled()) {
            try {
                cache.put(cacheKey, mapper.writeValueAsString(response));
            } catch (Exception e) {
                log.warn("[AI] Failed to serialize analysis result for cache: {}", e.getMessage());
            }
        }

        return response;
    }

    /**
     * Legacy single-shot analysis path (apm.ai.analysis.agent.enabled=false, or direct fallback).
     */
    private AiAnalysisResponse analyzeSingleShot(AiAnalysisRequest request, List<LogDTO> errorLogs,
                                                 List<AiAnalysisResponse.ErrorCluster> clusters,
                                                 String logsBlock) {
        String systemPrompt = PromptTemplates.LOG_ANALYSIS.systemPrompt();
        String userMessage = PromptTemplates.LOG_ANALYSIS.formatUserMessage(
                request.getService() != null ? request.getService() : "unknown",
                (long) errorLogs.size(),
                logsBlock);

        LlmClient.ChatResult result = llmClient.chatWithUsage(systemPrompt, userMessage);
        String llmResponse = result.getContent();
        AiAnalysisResponse response = parseResponse(llmResponse);
        response.setTokenUsage(result.getUsage());
        response.setTotalErrors(errorLogs.size());
        response.setModel(props.getLlm().getModel());
        response.setErrorClusters(clusters);
        response.setRawResponse(llmResponse);
        response.setEvidence(Collections.emptyList());
        response.setSteps(Collections.emptyList());
        response.setToolCallCount(0);
        response.setAgentUsed(false);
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
