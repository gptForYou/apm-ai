package com.apm.server.ai;

import com.apm.common.model.LogDTO;
import com.apm.server.ai.agent.AnalysisAgent;
import com.apm.server.ai.dto.AiAnalysisRequest;
import com.apm.server.ai.dto.AiAnalysisResponse;
import com.apm.server.ai.prompt.PromptTemplates;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 现有 LlmClient + AnalysisAgent 路径，行为与改造前保持一致。
 */
public class LegacyAnalysisEngine implements AnalysisEngine {

    private static final Logger log = LoggerFactory.getLogger(LegacyAnalysisEngine.class);

    private final LlmClient llmClient;
    private final AiProperties props;
    private final AnalysisAgent analysisAgent;
    private final ObjectMapper mapper = new ObjectMapper();

    public LegacyAnalysisEngine(LlmClient llmClient, AiProperties props, AnalysisAgent analysisAgent) {
        this.llmClient = llmClient;
        this.props = props;
        this.analysisAgent = analysisAgent;
    }

    @Override
    public AiAnalysisResponse analyze(AiAnalysisRequest request,
                                      List<LogDTO> errorLogs,
                                      List<AiAnalysisResponse.ErrorCluster> clusters,
                                      String logsBlock,
                                      long startTime,
                                      long endTime) {
        AiProperties.Agent agentCfg = props.getAnalysis().getAgent();
        if (agentCfg != null && agentCfg.isEnabled() && analysisAgent != null) {
            try {
                return analysisAgent.analyze(request, errorLogs, clusters, logsBlock, startTime, endTime);
            } catch (Exception e) {
                log.warn("[AI] Read-only analysis agent failed, falling back to single-shot analysis: {}",
                        safeMessage(e));
            }
        }
        return analyzeSingleShot(request, errorLogs, clusters, logsBlock);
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
     * Parse LLM JSON response, extracting rootCause and suggestions.
     */
    private AiAnalysisResponse parseResponse(String llmResponse) {
        AiAnalysisResponse resp = new AiAnalysisResponse();
        resp.setRawResponse(llmResponse);
        resp.setModel(props.getLlm().getModel());

        try {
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
            log.warn("[AI] Failed to parse LLM JSON response, returning raw text: {}", safeMessage(e));
            resp.setRootCause(llmResponse);
            resp.setSuggestions(Collections.singletonList("Please review the raw AI response for details."));
        }

        return resp;
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        if (message == null) {
            return error.getClass().getSimpleName();
        }
        message = message.replace('\n', ' ').replace('\r', ' ');
        return message.length() > 300 ? message.substring(0, 300) : message;
    }
}
