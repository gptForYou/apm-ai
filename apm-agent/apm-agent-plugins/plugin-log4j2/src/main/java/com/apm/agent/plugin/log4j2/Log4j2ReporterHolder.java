package com.apm.agent.plugin.log4j2;

import com.apm.agent.reporter.GRPCReporter;
import com.apm.protocol.log.LogEntry;
import com.apm.protocol.log.LogLevel;

/**
 * 日志上报挂钩：把捕获到的日志数据交给全局 gRPC 上报器，由 Agent 批量上报到 Server。
 * <p>
 * 由 {@link Log4j2Plugin} 在安装时注入 {@code reporter}，之后 Advice 每捕获一条日志即转交此处，
 * 无实际 gRPC 调用（真正发送在 GRPCReporter 的异步队列/定时批量）。
 */
public final class Log4j2ReporterHolder {

    private static volatile GRPCReporter reporter;
    private static volatile String serviceName = "unknown-service";
    private static volatile String serviceInstance = "unknown-instance";

    private Log4j2ReporterHolder() {
    }

    public static void init(GRPCReporter reporter, String serviceName, String serviceInstance) {
        Log4j2ReporterHolder.reporter = reporter;
        if (serviceName != null) {
            Log4j2ReporterHolder.serviceName = serviceName;
        }
        if (serviceInstance != null) {
            Log4j2ReporterHolder.serviceInstance = serviceInstance;
        }
    }

    /**
     * 触发一次日志上报。
     */
    public static void report(Object span, String traceId, String spanId,
                              String level, String logger, String thread,
                              String message, String throwable) {
        GRPCReporter r = reporter;
        if (r == null) {
            return;
        }
        try {
            LogEntry entry = LogEntry.newBuilder()
                    .setServiceName(serviceName)
                    .setServiceInstance(serviceInstance)
                    .setTraceId(traceId != null ? traceId : "")
                    .setSpanId(spanId != null ? spanId : "")
                    .setTimestamp(System.currentTimeMillis())
                    .setLevel(mapLevel(level))
                    .setThread(thread != null ? thread : "")
                    .setLogger(logger != null ? logger : "")
                    .setMessage(message != null ? message : "")
                    .setStackTrace(throwable != null ? throwable : "")
                    .build();
            r.reportLog(entry);
        } catch (Throwable ignored) {
            // 静默失败，不影响业务
        }
    }

    private static LogLevel mapLevel(String level) {
        if (level == null) {
            return LogLevel.INFO;
        }
        switch (level.toUpperCase()) {
            case "TRACE": return LogLevel.TRACE;
            case "DEBUG": return LogLevel.DEBUG;
            case "WARN": return LogLevel.WARN;
            case "ERROR": return LogLevel.ERROR;
            case "FATAL": return LogLevel.ERROR;
            default: return LogLevel.INFO;
        }
    }
}