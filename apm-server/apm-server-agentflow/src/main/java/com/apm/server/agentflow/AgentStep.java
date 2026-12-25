package com.apm.server.agentflow;

import com.apm.server.ai.dto.TokenUsage;

/**
 * 单个 Agent 步骤的时间线记录。
 */
public class AgentStep {

    private int seq;
    private String agent;
    private String action;
    private String tool;
    private boolean success;
    private String summary;
    private TokenUsage tokenUsage = TokenUsage.zero();
    private long durationMs;

    public int getSeq() { return seq; }
    public void setSeq(int seq) { this.seq = seq; }
    public String getAgent() { return agent; }
    public void setAgent(String agent) { this.agent = agent; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getTool() { return tool; }
    public void setTool(String tool) { this.tool = tool; }
    public boolean isSuccess() { return success; }
    public void setSuccess(boolean success) { this.success = success; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public TokenUsage getTokenUsage() { return tokenUsage; }
    public void setTokenUsage(TokenUsage tokenUsage) { this.tokenUsage = tokenUsage; }
    public long getDurationMs() { return durationMs; }
    public void setDurationMs(long durationMs) { this.durationMs = durationMs; }
}
