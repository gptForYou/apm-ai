package com.apm.common.model;

import lombok.Builder;
import lombok.Data;

import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * Span 数据模型 —— Agent 与 Server 共用的 POJO 表示
 */
@Data
@Builder
public class SpanDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    private String spanId;
    private String parentSpanId;
    private String traceId;
    private String serviceName;
    private String operationName;

    /** ENTRY / EXIT / LOCAL */
    private String spanType;

    /** HTTP / DATABASE / RPC / MQ / CACHE */
    private String spanLayer;

    private long startTime;
    private long endTime;
    private boolean error;

    /** 异常类别（简单名） */
    private String errorKind;

    /** 异常类全名 */
    private String errorClass;

    /** 异常消息 */
    private String errorMessage;

    /** 异常堆栈 */
    private String errorStack;

    private Map<String, String> tags;
    private List<LogEventDTO> logs;

    /** 远端地址（Exit Span） */
    private String peer;

    @Data
    @Builder
    public static class LogEventDTO implements Serializable {
        private static final long serialVersionUID = 1L;
        private long time;
        private Map<String, String> data;
    }
}
