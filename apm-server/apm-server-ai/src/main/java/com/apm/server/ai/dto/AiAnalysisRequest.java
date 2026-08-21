package com.apm.server.ai.dto;

/**
 * Log anomaly analysis request.
 */
public class AiAnalysisRequest {

    private String service;
    private String startTime;
    private String endTime;
    private String keyword;

    public String getService() { return service; }
    public void setService(String service) { this.service = service; }
    public String getStartTime() { return startTime; }
    public void setStartTime(String startTime) { this.startTime = startTime; }
    public String getEndTime() { return endTime; }
    public void setEndTime(String endTime) { this.endTime = endTime; }
    public String getKeyword() { return keyword; }
    public void setKeyword(String keyword) { this.keyword = keyword; }
}
