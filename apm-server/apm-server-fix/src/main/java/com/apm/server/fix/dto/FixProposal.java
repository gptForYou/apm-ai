package com.apm.server.fix.dto;

import com.apm.server.ai.dto.TokenUsage;

import java.util.List;

/**
 * 修复方案（LLM 生成）
 */
public class FixProposal {

    private String proposalId;
    private String traceId;
    private String summary;
    private double confidence;
    private List<CodeChange> changes;
    private String status; // PROPOSED, CONFIRMED, EXECUTING, SUCCESS, FAILED, CANCELLED
    private String errorMessage;
    /** Token usage consumed by generating this proposal */
    private TokenUsage tokenUsage = TokenUsage.zero();

    public String getProposalId() { return proposalId; }
    public void setProposalId(String proposalId) { this.proposalId = proposalId; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public double getConfidence() { return confidence; }
    public void setConfidence(double confidence) { this.confidence = confidence; }
    public List<CodeChange> getChanges() { return changes; }
    public void setChanges(List<CodeChange> changes) { this.changes = changes; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public TokenUsage getTokenUsage() { return tokenUsage; }
    public void setTokenUsage(TokenUsage tokenUsage) { this.tokenUsage = tokenUsage; }

    /**
     * 单个文件的代码变更
     */
    public static class CodeChange {
        private String file;
        private int lineStart;
        private int lineEnd;
        private String description;
        private String originalCode;
        private String fixedCode;
        private String diff;

        public String getFile() { return file; }
        public void setFile(String file) { this.file = file; }
        public int getLineStart() { return lineStart; }
        public void setLineStart(int lineStart) { this.lineStart = lineStart; }
        public int getLineEnd() { return lineEnd; }
        public void setLineEnd(int lineEnd) { this.lineEnd = lineEnd; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public String getOriginalCode() { return originalCode; }
        public void setOriginalCode(String originalCode) { this.originalCode = originalCode; }
        public String getFixedCode() { return fixedCode; }
        public void setFixedCode(String fixedCode) { this.fixedCode = fixedCode; }
        public String getDiff() { return diff; }
        public void setDiff(String diff) { this.diff = diff; }
    }
}
