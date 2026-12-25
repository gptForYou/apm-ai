package com.apm.server.agentflow;

import com.apm.server.ai.dto.AiAnalysisResponse;
import com.apm.server.ai.dto.TokenUsage;
import com.apm.server.fix.CodeAgentService;
import com.apm.server.fix.dto.FixProposal;
import com.apm.server.fix.dto.FixResult;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 一次 Multi-Agent 运行的状态。
 */
public class AgentRun {

    private final String runId;
    private final String traceId;
    private final String stage;
    private volatile String status;
    private volatile String currentNode;
    private volatile AiAnalysisResponse analysis;
    private volatile List<CodeAgentService.CodeContext> codeContexts;
    private volatile FixProposal proposal;
    private volatile FixResult fixResult;
    private volatile String error;
    private final List<AgentStep> steps = new CopyOnWriteArrayList<>();
    private volatile TokenUsage totalUsage = TokenUsage.zero();
    private final long startTime;
    private volatile long endTime;

    public AgentRun(String runId, String traceId, String stage, String status) {
        this.runId = runId;
        this.traceId = traceId;
        this.stage = stage;
        this.status = status;
        this.startTime = System.currentTimeMillis();
    }

    public String getRunId() { return runId; }
    public String getTraceId() { return traceId; }
    public String getStage() { return stage; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getCurrentNode() { return currentNode; }
    public void setCurrentNode(String currentNode) { this.currentNode = currentNode; }
    public AiAnalysisResponse getAnalysis() { return analysis; }
    public void setAnalysis(AiAnalysisResponse analysis) { this.analysis = analysis; }
    public List<CodeAgentService.CodeContext> getCodeContexts() { return codeContexts; }
    public void setCodeContexts(List<CodeAgentService.CodeContext> codeContexts) { this.codeContexts = codeContexts; }
    public FixProposal getProposal() { return proposal; }
    public void setProposal(FixProposal proposal) { this.proposal = proposal; }
    public FixResult getFixResult() { return fixResult; }
    public void setFixResult(FixResult fixResult) { this.fixResult = fixResult; }
    public String getError() { return error; }
    public void setError(String error) { this.error = error; }
    public List<AgentStep> getSteps() { return steps; }
    public TokenUsage getTotalUsage() { return totalUsage; }
    public void setTotalUsage(TokenUsage totalUsage) { this.totalUsage = totalUsage; }
    public long getStartTime() { return startTime; }
    public long getEndTime() { return endTime; }
    public void setEndTime(long endTime) { this.endTime = endTime; }
}
