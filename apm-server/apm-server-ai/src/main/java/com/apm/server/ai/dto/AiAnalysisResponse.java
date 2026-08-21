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
    /** LLM raw response (for debugging) */
    private String rawResponse;
    /** LLM model used */
    private String model;
    /** Total error logs analyzed */
    private int totalErrors;
    /** Whether result came from cache */
    private boolean cached;

    public String getRootCause() { return rootCause; }
    public void setRootCause(String rootCause) { this.rootCause = rootCause; }
    public List<String> getSuggestions() { return suggestions; }
    public void setSuggestions(List<String> suggestions) { this.suggestions = suggestions; }
    public List<ErrorCluster> getErrorClusters() { return errorClusters; }
    public void setErrorClusters(List<ErrorCluster> errorClusters) { this.errorClusters = errorClusters; }
    public String getRawResponse() { return rawResponse; }
    public void setRawResponse(String rawResponse) { this.rawResponse = rawResponse; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public int getTotalErrors() { return totalErrors; }
    public void setTotalErrors(int totalErrors) { this.totalErrors = totalErrors; }
    public boolean isCached() { return cached; }
    public void setCached(boolean cached) { this.cached = cached; }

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
}
