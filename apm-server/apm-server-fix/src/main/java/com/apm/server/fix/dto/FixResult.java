package com.apm.server.fix.dto;

/**
 * 修复执行结果
 */
public class FixResult {

    private String proposalId;
    private String status; // EXECUTING, COMPILING, PUSHING, SUCCESS, FAILED
    private String branch;
    private String commitId;
    private String commitMessage;
    private String prUrl;
    private String buildOutput;
    private String errorMessage;
    private long startTime;
    private long endTime;

    public String getProposalId() { return proposalId; }
    public void setProposalId(String proposalId) { this.proposalId = proposalId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getBranch() { return branch; }
    public void setBranch(String branch) { this.branch = branch; }
    public String getCommitId() { return commitId; }
    public void setCommitId(String commitId) { this.commitId = commitId; }
    public String getCommitMessage() { return commitMessage; }
    public void setCommitMessage(String commitMessage) { this.commitMessage = commitMessage; }
    public String getPrUrl() { return prUrl; }
    public void setPrUrl(String prUrl) { this.prUrl = prUrl; }
    public String getBuildOutput() { return buildOutput; }
    public void setBuildOutput(String buildOutput) { this.buildOutput = buildOutput; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public long getStartTime() { return startTime; }
    public void setStartTime(long startTime) { this.startTime = startTime; }
    public long getEndTime() { return endTime; }
    public void setEndTime(long endTime) { this.endTime = endTime; }
}
