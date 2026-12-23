package com.apm.server.ai.dto;

import java.util.List;
import java.util.Map;

/**
 * Log anomaly analysis response from AI engine.
 */
public class AiAnalysisResponse {

    /** Root cause summary */
    private String rootCause;
    /** Fix suggestions */
    private List<String> suggestions;
    /** Key error logs found (message + count) */
    private List<ErrorCluster> errorClusters;
    /** Evidence collected by the read-only analysis agent */
    private List<String> evidence;
    /** Tool calls made by the analysis agent (for transparency) */
    private List<AnalysisStep> steps;
    /** Whether the bounded analysis agent was used */
    private boolean agentUsed;
    /** Number of read-only tool calls executed */
    private int toolCallCount;
    /** LLM raw response (for debugging) */
    private String rawResponse;
    /** LLM model used */
    private String model;
    /** Total error logs analyzed */
    private int totalErrors;
    /** Whether result came from cache */
    private boolean cached;
    /** Token usage consumed by this analysis request */
    private TokenUsage tokenUsage = TokenUsage.zero();

    public String getRootCause() { return rootCause; }
    public void setRootCause(String rootCause) { this.rootCause = rootCause; }
    public List<String> getSuggestions() { return suggestions; }
    public void setSuggestions(List<String> suggestions) { this.suggestions = suggestions; }
    public List<ErrorCluster> getErrorClusters() { return errorClusters; }
    public void setErrorClusters(List<ErrorCluster> errorClusters) { this.errorClusters = errorClusters; }
    public List<String> getEvidence() { return evidence; }
    public void setEvidence(List<String> evidence) { this.evidence = evidence; }
    public List<AnalysisStep> getSteps() { return steps; }
    public void setSteps(List<AnalysisStep> steps) { this.steps = steps; }
    public boolean isAgentUsed() { return agentUsed; }
    public void setAgentUsed(boolean agentUsed) { this.agentUsed = agentUsed; }
    public int getToolCallCount() { return toolCallCount; }
    public void setToolCallCount(int toolCallCount) { this.toolCallCount = toolCallCount; }
    public String getRawResponse() { return rawResponse; }
    public void setRawResponse(String rawResponse) { this.rawResponse = rawResponse; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public int getTotalErrors() { return totalErrors; }
    public void setTotalErrors(int totalErrors) { this.totalErrors = totalErrors; }
    public boolean isCached() { return cached; }
    public void setCached(boolean cached) { this.cached = cached; }
    public TokenUsage getTokenUsage() { return tokenUsage; }
    public void setTokenUsage(TokenUsage tokenUsage) { this.tokenUsage = tokenUsage; }

    /**
     * A cluster of similar error logs.
     */
    public static class ErrorCluster {
        /** Representative log message (first occurrence) */
        private String message;
        /** Number of times this exact message appeared */
        private int count;
        /** Sample trace IDs (up to 3) */
        private List<String> sampleTraceIds;
        /** Log level */
        private String level;
        /** Service name */
        private String service;

        public String getMessage() { return message; }
        public void setMessage(String message) { this.message = message; }
        public int getCount() { return count; }
        public void setCount(int count) { this.count = count; }
        public List<String> getSampleTraceIds() { return sampleTraceIds; }
        public void setSampleTraceIds(List<String> sampleTraceIds) { this.sampleTraceIds = sampleTraceIds; }
        public String getLevel() { return level; }
        public void setLevel(String level) { this.level = level; }
        public String getService() { return service; }
        public void setService(String service) { this.service = service; }
    }

    /**
     * One read-only tool invocation executed by the analysis agent.
     */
    public static class AnalysisStep {
        private int step;
        private String tool;
        private Map<String, Object> arguments;
        private boolean success;
        private String summary;
        private String observation;

        public int getStep() { return step; }
        public void setStep(int step) { this.step = step; }
        public String getTool() { return tool; }
        public void setTool(String tool) { this.tool = tool; }
        public Map<String, Object> getArguments() { return arguments; }
        public void setArguments(Map<String, Object> arguments) { this.arguments = arguments; }
        public boolean isSuccess() { return success; }
        public void setSuccess(boolean success) { this.success = success; }
        public String getSummary() { return summary; }
        public void setSummary(String summary) { this.summary = summary; }
        public String getObservation() { return observation; }
        public void setObservation(String observation) { this.observation = observation; }
    }
}
