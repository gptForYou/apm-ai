package com.apm.server.ai.agent;

import com.apm.common.model.LogDTO;
import com.apm.server.ai.AiProperties;
import com.apm.server.ai.LlmClient;
import com.apm.server.ai.dto.AiAnalysisRequest;
import com.apm.server.ai.dto.AiAnalysisResponse;
import com.apm.server.ai.dto.TokenUsage;
import com.apm.server.ai.prompt.PromptTemplates;
import com.apm.server.storage.spi.JvmMetricStorage;
import com.apm.server.storage.spi.LogStorage;
import com.apm.server.storage.spi.TraceStorage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Bounded read-only analysis agent.
 *
 * <p>Loop: LLM chooses read-only tool calls -> backend executes tools against APM storage ->
 * observations are appended to the conversation -> LLM eventually returns a final structured
 * root cause + suggestions + evidence. Steps, tool-call caps and result sizes are bounded so
 * the model cannot loop forever or pull unbounded data. All tools are read-only; no mutation,
 * shell execution or repository access is exposed here.</p>
 */
public class AnalysisAgent {

    private static final Logger log = LoggerFactory.getLogger(AnalysisAgent.class);

    private final LlmClient llmClient;
    private final AiProperties props;
    private final LogStorage logStorage;
    private final TraceStorage traceStorage;
    private final JvmMetricStorage metricStorage;
    private final ObjectMapper mapper = new ObjectMapper();

    public AnalysisAgent(LlmClient llmClient, AiProperties props,
                         LogStorage logStorage, TraceStorage traceStorage, JvmMetricStorage metricStorage) {
        this.llmClient = llmClient;
        this.props = props;
        this.logStorage = logStorage;
        this.traceStorage = traceStorage;
        this.metricStorage = metricStorage;
    }

    /**
     * Run bounded multi-turn analysis for an analysis request.
     */
    public AiAnalysisResponse analyze(AiAnalysisRequest request,
                                      List<LogDTO> initialLogs,
                                      List<AiAnalysisResponse.ErrorCluster> clusters,
                                      String logsBlock,
                                      long startTime,
                                      long endTime) {
        AiProperties.Agent cfg = props.getAnalysis().getAgent();
        int maxSteps = Math.max(1, Math.min(8, cfg.getMaxSteps()));
        int maxCallsPerStep = Math.max(1, Math.min(5, cfg.getMaxToolCallsPerStep()));
        int maxResultChars = Math.max(500, Math.min(20000, cfg.getMaxToolResultChars()));
        long maxDurationMs = Math.max(1000, Math.min(600000, cfg.getMaxDurationMs()));
        long deadlineNanos = System.nanoTime() + maxDurationMs * 1_000_000L;
        int maxLogsPerTool = props.getAnalysis().getMaxLogsPerRequest();

        ReadOnlyTools readOnlyTools = new ReadOnlyTools(logStorage, traceStorage, metricStorage,
                startTime, endTime, request.getService(), request.getKeyword(), maxLogsPerTool);
        Map<String, AnalysisTool> tools = readOnlyTools.registry();

        String systemPrompt = PromptTemplates.ANALYSIS_AGENT.systemPrompt()
                .replace("{{TOOL_DESCRIPTIONS}}", readOnlyTools.describeAll().trim())
                .replace("{{MAX_TOOL_CALLS}}", String.valueOf(maxCallsPerStep));
        String window = "start=" + startTime + " (" + iso(startTime) + "), end=" + endTime
                + " (" + iso(endTime) + ")";
        String serviceLabel = request.getService() == null || request.getService().trim().isEmpty()
                ? "all services" : request.getService().trim();
        String initialMessage = PromptTemplates.ANALYSIS_AGENT.formatUserMessage(
                serviceLabel, (long) initialLogs.size(), logsBlock, window, request.getKeyword());

        List<LlmClient.ChatMessage> history = new ArrayList<>();
        history.add(new LlmClient.ChatMessage("user", initialMessage));

        List<AiAnalysisResponse.AnalysisStep> steps = new ArrayList<>();
        TokenUsage totalUsage = TokenUsage.zero();
        int toolCallCount = 0;
        int stepSeq = 0;

        for (int round = 1; round <= maxSteps; round++) {
            if (deadlineExceeded(deadlineNanos)) {
                log.warn("[AnalysisAgent] time budget {}ms exceeded before round {}", maxDurationMs, round);
                break;
            }
            LlmClient.ChatResult chatResult = llmClient.chatWithUsage(systemPrompt, history);
            totalUsage.add(chatResult.getUsage());
            String raw = chatResult.getContent();
            history.add(new LlmClient.ChatMessage("assistant", raw));

            JsonNode node = parseJsonObject(raw);
            if (node == null) {
                log.warn("[AnalysisAgent] round={} invalid JSON response", round);
                if (round < maxSteps) {
                    history.add(new LlmClient.ChatMessage("user",
                            "Your previous response was not valid JSON. Return ONLY one JSON object following the protocol."));
                    continue;
                }
                break;
            }

            String action = node.path("action").asText("").trim().toLowerCase(Locale.ROOT);
            if (action.isEmpty()) {
                if (node.has("rootCause") || node.has("suggestions")) {
                    action = "final";
                } else if (node.has("tool") || node.has("calls")) {
                    action = "tool";
                }
            }

            if ("final".equals(action)) {
                return buildFinalResponse(node, raw, clusters, initialLogs.size(), steps, toolCallCount, totalUsage);
            }

            if (!"tool".equals(action)) {
                log.warn("[AnalysisAgent] round={} unknown action '{}'", round, action);
                if (round < maxSteps) {
                    history.add(new LlmClient.ChatMessage("user",
                            "Unknown action. Use {\"action\":\"tool\",...} or {\"action\":\"final\",...}."));
                    continue;
                }
                break;
            }

            List<JsonNode> calls = extractToolCalls(node);
            if (calls.isEmpty()) {
                if (round < maxSteps) {
                    history.add(new LlmClient.ChatMessage("user",
                            "No tool call found. Provide {\"action\":\"tool\",\"calls\":[...]} or return final JSON."));
                    continue;
                }
                break;
            }

            StringBuilder observation = new StringBuilder("Tool observations:\n");
            int executed = 0;
            for (JsonNode call : calls) {
                if (executed >= maxCallsPerStep) {
                    observation.append("\n(additional tool calls were skipped: per-round limit ")
                            .append(maxCallsPerStep).append(" reached)\n");
                    break;
                }
                String toolName = call.path("tool").asText("").trim();
                JsonNode argsNode = call.get("arguments");
                Map<String, Object> argsMap = sanitizeArgs(argsNode);
                if (argsNode == null || argsNode.isNull()) {
                    argsNode = mapper.createObjectNode();
                }

                AnalysisTool tool = tools.get(toolName);
                AnalysisTool.ToolResult result;
                if (tool == null) {
                    result = AnalysisTool.ToolResult.failure(
                            "unknown tool '" + toolName + "'. Available tools: " + tools.keySet());
                } else {
                    result = tool.execute(argsNode);
                }

                stepSeq++;
                executed++;
                toolCallCount++;

                AiAnalysisResponse.AnalysisStep step = new AiAnalysisResponse.AnalysisStep();
                step.setStep(stepSeq);
                step.setTool(toolName);
                step.setArguments(argsMap);
                step.setSuccess(result.isSuccess());
                step.setSummary(truncate(result.getSummary(), 500));
                step.setObservation(truncate(result.getData(), 1000));
                steps.add(step);

                log.info("[AnalysisAgent] step={} tool={} args={} success={} summary={}",
                        stepSeq, toolName, truncate(argsMap.toString(), 300),
                        result.isSuccess(), truncate(result.getSummary(), 200));

                observation.append("\n### ").append(executed).append(". ").append(toolName)
                        .append(" args=").append(truncate(argsMap.toString(), 400)).append("\n")
                        .append("status=").append(result.isSuccess() ? "success" : "failed").append("\n")
                        .append("summary=").append(result.getSummary()).append("\n");
                if (!result.getData().isEmpty()) {
                    observation.append("data:\n")
                            .append(truncate(result.getData(), maxResultChars)).append("\n");
                }
            }

            if (executed == 0) {
                if (round < maxSteps) {
                    history.add(new LlmClient.ChatMessage("user",
                            "No tool was executed. Provide valid tool names from the available catalog."));
                    continue;
                }
                break;
            }
            observation.append("\nContinue investigating if needed, otherwise return the final JSON answer.");
            history.add(new LlmClient.ChatMessage("user", observation.toString()));
        }

        // Investigation budget exhausted: force one final synthesis call without tools.
        log.info("[AnalysisAgent] investigation rounds exhausted (maxSteps={}), requesting final synthesis", maxSteps);
        String finalSystemPrompt = systemPrompt
                + "\nIMPORTANT: Do NOT call any tool now. Return the final JSON with action=final based only on observations so far.";
        history.add(new LlmClient.ChatMessage("user",
                "Maximum investigation rounds reached. Do not call tools. Return action=final JSON now "
                        + "with rootCause, suggestions and evidence."));
        if (deadlineExceeded(deadlineNanos)) {
            log.warn("[AnalysisAgent] time budget {}ms exceeded; returning degraded result", maxDurationMs);
            return fallbackResponse("Analysis agent time budget exceeded (" + maxDurationMs
                    + "ms). Partial tool observations collected: " + steps.size(), clusters,
                    initialLogs.size(), steps, toolCallCount, totalUsage);
        }
        LlmClient.ChatResult finalChat = llmClient.chatWithUsage(finalSystemPrompt, history);
        totalUsage.add(finalChat.getUsage());
        String finalRaw = finalChat.getContent();
        JsonNode finalNode = parseJsonObject(finalRaw);
        if (finalNode != null) {
            return buildFinalResponse(finalNode, finalRaw, clusters, initialLogs.size(), steps, toolCallCount, totalUsage);
        }
        return fallbackResponse(finalRaw, clusters, initialLogs.size(), steps, toolCallCount, totalUsage);
    }

    private static boolean deadlineExceeded(long deadlineNanos) {
        return System.nanoTime() - deadlineNanos >= 0;
    }

    private AiAnalysisResponse buildFinalResponse(JsonNode node, String raw,
                                                  List<AiAnalysisResponse.ErrorCluster> clusters,
                                                  int totalErrors,
                                                  List<AiAnalysisResponse.AnalysisStep> steps,
                                                  int toolCallCount,
                                                  TokenUsage tokenUsage) {
        AiAnalysisResponse resp = new AiAnalysisResponse();
        String rootCause = node.path("rootCause").asText("").trim();
        if (rootCause.isEmpty()) {
            rootCause = node.path("action").asText("").equals("final") && node.has("rootCause")
                    ? "" : raw;
        }
        resp.setRootCause(rootCause.isEmpty() ? "AI 分析未返回明确根因" : rootCause);
        resp.setSuggestions(toStringList(node.get("suggestions")));
        resp.setEvidence(toStringList(node.get("evidence")));
        resp.setErrorClusters(clusters == null ? Collections.<AiAnalysisResponse.ErrorCluster>emptyList() : clusters);
        resp.setTotalErrors(totalErrors);
        resp.setModel(props.getLlm().getModel());
        resp.setRawResponse(raw);
        resp.setSteps(steps);
        resp.setToolCallCount(toolCallCount);
        resp.setAgentUsed(true);
        resp.setTokenUsage(tokenUsage == null ? TokenUsage.zero() : tokenUsage);
        return resp;
    }

    private AiAnalysisResponse fallbackResponse(String raw,
                                                List<AiAnalysisResponse.ErrorCluster> clusters,
                                                int totalErrors,
                                                List<AiAnalysisResponse.AnalysisStep> steps,
                                                int toolCallCount,
                                                TokenUsage tokenUsage) {
        AiAnalysisResponse resp = new AiAnalysisResponse();
        resp.setRootCause(raw == null ? "" : raw);
        resp.setSuggestions(Collections.singletonList("Please review the raw AI response for details."));
        resp.setEvidence(Collections.<String>emptyList());
        resp.setErrorClusters(clusters == null ? Collections.<AiAnalysisResponse.ErrorCluster>emptyList() : clusters);
        resp.setTotalErrors(totalErrors);
        resp.setModel(props.getLlm().getModel());
        resp.setRawResponse(raw);
        resp.setSteps(steps);
        resp.setToolCallCount(toolCallCount);
        resp.setAgentUsed(true);
        resp.setTokenUsage(tokenUsage == null ? TokenUsage.zero() : tokenUsage);
        return resp;
    }

    private List<JsonNode> extractToolCalls(JsonNode node) {
        List<JsonNode> calls = new ArrayList<>();
        JsonNode callsNode = node.get("calls");
        if (callsNode != null && callsNode.isArray()) {
            for (JsonNode item : callsNode) {
                if (item != null && item.isObject()) {
                    calls.add(item);
                }
            }
        } else if (node.has("tool")) {
            calls.add(node);
        }
        return calls;
    }

    private JsonNode parseJsonObject(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            String text = raw.trim();
            if (text.startsWith("```")) {
                text = text.replaceFirst("^```(?:json)?\\s*", "");
                if (text.endsWith("```")) {
                    text = text.substring(0, text.length() - 3);
                }
            }
            int first = text.indexOf('{');
            int last = text.lastIndexOf('}');
            if (first >= 0 && last > first) {
                text = text.substring(first, last + 1);
            }
            JsonNode node = mapper.readTree(text.trim());
            return node != null && node.isObject() ? node : null;
        } catch (Exception e) {
            return null;
        }
    }

    private List<String> toStringList(JsonNode node) {
        if (node == null || !node.isArray()) {
            return Collections.emptyList();
        }
        List<String> list = new ArrayList<>();
        for (JsonNode item : node) {
            String value = item.isTextual() ? item.asText() : item.toString();
            if (value != null && !value.trim().isEmpty()) {
                list.add(value.trim());
            }
        }
        return list;
    }

    private Map<String, Object> sanitizeArgs(JsonNode args) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (args == null || !args.isObject()) {
            return map;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = args.fields();
        int count = 0;
        while (fields.hasNext() && count < 10) {
            Map.Entry<String, JsonNode> entry = fields.next();
            String key = truncate(entry.getKey(), 50);
            JsonNode value = entry.getValue();
            Object safeValue;
            if (value == null || value.isNull()) {
                safeValue = null;
            } else if (value.isNumber()) {
                safeValue = value.numberValue();
            } else if (value.isBoolean()) {
                safeValue = value.asBoolean();
            } else if (value.isTextual()) {
                safeValue = truncate(value.asText(), 300);
            } else {
                safeValue = truncate(value.toString(), 300);
            }
            map.put(key, safeValue);
            count++;
        }
        return map;
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength) + "...";
    }

    private static String iso(long epochMs) {
        if (epochMs <= 0) {
            return "";
        }
        return DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(epochMs));
    }
}
