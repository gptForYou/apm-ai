package com.apm.common.model;

import java.io.Serializable;

/**
 * 日志数据模型 —— 一条日志记录
 */
public class LogDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long id;
    private String serviceName;
    private String serviceInstance;
    private String traceId;
    private String spanId;
    private long timestamp;
    private String level;
    private String thread;
    private String logger;
    private String message;

    /** 前端高亮展示的 message 片段（命中关键词用 <mark> 包裹），无高亮时为 null */
    private String highlightedMessage;

    private String stackTrace;

    public LogDTO() {
    }

    public LogDTO(String serviceName, String serviceInstance, String traceId, String spanId,
                  long timestamp, String level, String thread, String logger,
                  String message, String stackTrace) {
        this.serviceName = serviceName;
        this.serviceInstance = serviceInstance;
        this.traceId = traceId;
        this.spanId = spanId;
        this.timestamp = timestamp;
        this.level = level;
        this.thread = thread;
        this.logger = logger;
        this.message = message;
        this.stackTrace = stackTrace;
    }

    public String getServiceName() {
        return serviceName;
    }

    public void setServiceName(String serviceName) {
        this.serviceName = serviceName;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getServiceInstance() {
        return serviceInstance;
    }

    public void setServiceInstance(String serviceInstance) {
        this.serviceInstance = serviceInstance;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public String getSpanId() {
        return spanId;
    }

    public void setSpanId(String spanId) {
        this.spanId = spanId;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }

    public String getLevel() {
        return level;
    }

    public void setLevel(String level) {
        this.level = level;
    }

    public String getThread() {
        return thread;
    }

    public void setThread(String thread) {
        this.thread = thread;
    }

    public String getLogger() {
        return logger;
    }

    public void setLogger(String logger) {
        this.logger = logger;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public String getHighlightedMessage() {
        return highlightedMessage;
    }

    public void setHighlightedMessage(String highlightedMessage) {
        this.highlightedMessage = highlightedMessage;
    }

    public String getStackTrace() {
        return stackTrace;
    }

    public void setStackTrace(String stackTrace) {
        this.stackTrace = stackTrace;
    }
}