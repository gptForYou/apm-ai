package com.apm.common.model;

import lombok.Builder;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * Trace 数据模型 —— 一条完整链路
 */
@Data
@Builder
public class TraceDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    private String traceId;
    private String serviceName;
    private String serviceInstance;

    /** 入口端点（列表展示用，取 ENTRY span 的 operation_name） */
    private String endpoint;

    /** 链路起始时间 */
    private long startTime;

    /** 链路总耗时 */
    private long duration;

    /** 是否包含错误 */
    private boolean error;

    /** 链路包含的所有 Span */
    private List<SpanDTO> spans;
}
