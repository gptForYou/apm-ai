package com.apm.server.ai.dto;

/**
 * Conversational query request.
 */
public class ConversationRequest {

    private String question;
    private String service;

    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }
    public String getService() { return service; }
    public void setService(String service) { this.service = service; }
}
