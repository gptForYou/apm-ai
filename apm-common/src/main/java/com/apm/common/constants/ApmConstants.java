package com.apm.common.constants;

/**
 * APM 全局常量
 */
public final class ApmConstants {

    private ApmConstants() {}

    /** Trace 传播 Header Key */
    public static final String HEADER_TRACE_ID = "X-APM-TraceId";
    public static final String HEADER_SPAN_ID = "X-APM-SpanId";
    public static final String HEADER_SERVICE = "X-APM-Service";

    /** Span 类型 */
    public static final String SPAN_TYPE_ENTRY = "ENTRY";
    public static final String SPAN_TYPE_EXIT = "EXIT";
    public static final String SPAN_TYPE_LOCAL = "LOCAL";

    /** Span 层级 */
    public static final String LAYER_HTTP = "HTTP";
    public static final String LAYER_DATABASE = "DATABASE";
    public static final String LAYER_RPC = "RPC";
    public static final String LAYER_MQ = "MQ";
    public static final String LAYER_CACHE = "CACHE";

    /** 默认配置 */
    public static final int DEFAULT_GRPC_PORT = 11800;
    public static final int DEFAULT_HTTP_PORT = 12800;
    public static final double DEFAULT_SAMPLE_RATE = 1.0;
    public static final int DEFAULT_MAX_SPAN_COUNT = 300;
    public static final int DEFAULT_REPORT_BATCH_SIZE = 50;
    public static final long DEFAULT_REPORT_INTERVAL_MS = 2000;
}
