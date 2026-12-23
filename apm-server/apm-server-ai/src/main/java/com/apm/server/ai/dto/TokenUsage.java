package com.apm.server.ai.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * Token usage for one or more LLM calls.
 */
public class TokenUsage {

    /** Prompt/input tokens */
    private long promptTokens;
    /** Completion/output tokens */
    private long completionTokens;
    /** Total tokens reported by the provider (fallback: prompt + completion) */
    private long totalTokens;
    /** Prompt tokens served from provider-side prompt cache (cache hit tokens) */
    private long cachedTokens;
    /** Number of LLM calls aggregated into this usage */
    private int calls;

    public TokenUsage() {
    }

    public TokenUsage(long promptTokens, long completionTokens, long totalTokens, long cachedTokens) {
        this.promptTokens = promptTokens;
        this.completionTokens = completionTokens;
        this.totalTokens = totalTokens;
        this.cachedTokens = cachedTokens;
    }

    public static TokenUsage zero() {
        return new TokenUsage();
    }

    public static TokenUsage oneCall(long promptTokens, long completionTokens, long totalTokens, long cachedTokens) {
        TokenUsage usage = new TokenUsage(promptTokens, completionTokens, totalTokens, cachedTokens);
        usage.setCalls(1);
        return usage;
    }

    /**
     * Aggregate another usage into this one.
     */
    public void add(TokenUsage other) {
        if (other == null) {
            return;
        }
        this.promptTokens += other.promptTokens;
        this.completionTokens += other.completionTokens;
        this.totalTokens += other.totalTokens;
        this.cachedTokens += other.cachedTokens;
        this.calls += other.calls;
    }

    @JsonIgnore
    public boolean isEmpty() {
        return promptTokens == 0 && completionTokens == 0 && totalTokens == 0 && cachedTokens == 0 && calls == 0;
    }

    public long getPromptTokens() { return promptTokens; }
    public void setPromptTokens(long promptTokens) { this.promptTokens = promptTokens; }
    public long getCompletionTokens() { return completionTokens; }
    public void setCompletionTokens(long completionTokens) { this.completionTokens = completionTokens; }
    public long getTotalTokens() { return totalTokens; }
    public void setTotalTokens(long totalTokens) { this.totalTokens = totalTokens; }
    public long getCachedTokens() { return cachedTokens; }
    public void setCachedTokens(long cachedTokens) { this.cachedTokens = cachedTokens; }
    public int getCalls() { return calls; }
    public void setCalls(int calls) { this.calls = calls; }
}
