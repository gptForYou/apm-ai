package com.apm.common.context;

import java.util.UUID;

/**
 * Span —— 链路中的一个操作单元
 */
public class Span {

    private final String spanId;
    private final String parentSpanId;
    private final String traceId;
    private final String operationName;
    private final String spanType;
    private final String spanLayer;
    private final long startTime;

    private long endTime;
    private boolean error;
    private String peer;
    private final java.util.Map<String, String> tags = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.List<LogEvent> logs = new java.util.concurrent.CopyOnWriteArrayList<>();

    public Span(String traceId, String parentSpanId, String operationName, String spanType, String spanLayer) {
        this.spanId = generateId();
        this.traceId = traceId;
        this.parentSpanId = parentSpanId;
        this.operationName = operationName;
        this.spanType = spanType;
        this.spanLayer = spanLayer;
        this.startTime = System.currentTimeMillis();
    }

    public void tag(String key, String value) {
        if (key != null && value != null) {
            tags.put(key, value);
        }
    }

    public void log(String key, String value) {
        LogEvent event = new LogEvent(System.currentTimeMillis());
        event.addData(key, value);
        logs.add(event);
    }

    public void errorOccurred(Throwable t) {
        this.error = true;
        if (t != null) {
            log("error.kind", t.getClass().getName());
            log("error.message", t.getMessage() != null ? t.getMessage() : "null");
            log("error.stack", stackToString(t));
        }
    }

    public void finish() {
        this.endTime = System.currentTimeMillis();
    }

    private static String generateId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    private static String stackToString(Throwable t) {
        StringBuilder sb = new StringBuilder();
        StackTraceElement[] elements = t.getStackTrace();
        int limit = Math.min(elements.length, 10);
        for (int i = 0; i < limit; i++) {
            sb.append(elements[i].toString()).append("\n");
        }
        return sb.toString();
    }

    // --- Getters ---
    public String getSpanId() { return spanId; }
    public String getParentSpanId() { return parentSpanId; }
    public String getTraceId() { return traceId; }
    public String getOperationName() { return operationName; }
    public String getSpanType() { return spanType; }
    public String getSpanLayer() { return spanLayer; }
    public long getStartTime() { return startTime; }
    public long getEndTime() { return endTime; }
    public boolean isError() { return error; }
    public String getPeer() { return peer; }
    public void setPeer(String peer) { this.peer = peer; }
    public java.util.Map<String, String> getTags() { return tags; }
    public java.util.List<LogEvent> getLogs() { return logs; }

    /**
     * Span 内日志事件
     */
    public static class LogEvent {
        private final long time;
        private final java.util.Map<String, String> data = new java.util.HashMap<>();

        public LogEvent(long time) { this.time = time; }
        public void addData(String key, String value) { data.put(key, value); }
        public long getTime() { return time; }
        public java.util.Map<String, String> getData() { return data; }
    }
}
