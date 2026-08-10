package com.apm.common.context;

/**
 * Span 上报接口 —— 解耦 TraceContext（公共层）与具体 reporter 实现（Agent 侧）
 * <p>
 * 由 AgentBootstrap 启动后注入到 TraceContext，供 ByteBuddy Advice 跨 ClassLoader 调用。
 */
public interface SpanReporter {
    void report(Span span);
}
