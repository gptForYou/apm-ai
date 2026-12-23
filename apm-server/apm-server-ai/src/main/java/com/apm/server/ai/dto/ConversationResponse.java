package com.apm.server.ai.dto;

import java.util.List;
import java.util.Map;

/**
 * Conversational query response.
 */
public class ConversationResponse {

    /** Natural language answer */
    private String answer;
    /** Query type recognized: traces | logs | metrics | topology | diagnose */
    private String queryType;
    /** Structured query parameters applied */
    private Map<String, Object> queryParams;
    /** Query result data */
    private List<Map<String, Object>> data;
    /** Total results found */
    private long total;
    /** LLM model used */
    private String model;
    /** Whether result came from cache */
    private boolean cached;
    /** Token usage consumed by this query request */
    private TokenUsage tokenUsage = TokenUsage.zero();

    public String getAnswer() { return answer; }
    public void setAnswer(String answer) { this.answer = answer; }
    public String getQueryType() { return queryType; }
    public void setQueryType(String queryType) { this.queryType = queryType; }
    public Map<String, Object> getQueryParams() { return queryParams; }
    public void setQueryParams(Map<String, Object> queryParams) { this.queryParams = queryParams; }
    public List<Map<String, Object>> getData() { return data; }
    public void setData(List<Map<String, Object>> data) { this.data = data; }
    public long getTotal() { return total; }
    public void setTotal(long total) { this.total = total; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public boolean isCached() { return cached; }
    public void setCached(boolean cached) { this.cached = cached; }
    public TokenUsage getTokenUsage() { return tokenUsage; }
    public void setTokenUsage(TokenUsage tokenUsage) { this.tokenUsage = tokenUsage; }
}
