package com.apm.server.ai.dto;

/**
 * One AI request record (analysis / query / fix) with token usage.
 */
public class TokenUsageRecord {

    private long id;
    /** analysis | query | fix */
    private String type;
    private long timestamp;
    private String model;
    /** Request target: service name, question or trace id */
    private String target;
    private long promptTokens;
    private long completionTokens;
    private long totalTokens;
    /** Provider-side prompt cache hit tokens */
    private long cachedTokens;
    /** Number of LLM calls made by this request */
    private int llmCalls;
    /** Whether the result came from APM's local result cache (no LLM call) */
    private boolean cacheHit;
    private long durationMs;

    public long getId() { return id; }
    public void setId(long id) { this.id = id; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public long getTimestamp() { return timestamp; }
    public void setTimestamp(long timestamp) { this.timestamp = timestamp; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public String getTarget() { return target; }
    public void setTarget(String target) { this.target = target; }
    public long getPromptTokens() { return promptTokens; }
    public void setPromptTokens(long promptTokens) { this.promptTokens = promptTokens; }
    public long getCompletionTokens() { return completionTokens; }
    public void setCompletionTokens(long completionTokens) { this.completionTokens = completionTokens; }
    public long getTotalTokens() { return totalTokens; }
    public void setTotalTokens(long totalTokens) { this.totalTokens = totalTokens; }
    public long getCachedTokens() { return cachedTokens; }
    public void setCachedTokens(long cachedTokens) { this.cachedTokens = cachedTokens; }
    public int getLlmCalls() { return llmCalls; }
    public void setLlmCalls(int llmCalls) { this.llmCalls = llmCalls; }
    public boolean isCacheHit() { return cacheHit; }
    public void setCacheHit(boolean cacheHit) { this.cacheHit = cacheHit; }
    public long getDurationMs() { return durationMs; }
    public void setDurationMs(long durationMs) { this.durationMs = durationMs; }
}
