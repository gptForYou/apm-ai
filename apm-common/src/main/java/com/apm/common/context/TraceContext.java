package com.apm.common.context;

import com.apm.common.constants.ApmConstants;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;

/**
 * TraceContext —— 基于 ThreadLocal 的链路上下文
 * <p>
 * 每个线程维护一个 Span 栈，支持嵌套调用。
 * Span 结束后自动上报到 SpanReporter。
 */
public class TraceContext {

    private static final ThreadLocal<Deque<Span>> SPAN_STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<String> TRACE_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> REMOTE_PARENT_ID = new ThreadLocal<>();
    private static volatile SpanReporter reporter;

    /**
     * 由 AgentBootstrap 在 reporter 启动后调用，设置全局上报器
     */
    public static void setReporter(SpanReporter r) {
        reporter = r;
    }

    /**
     * 设置远端父 SpanId（跨进程透传时由上游服务传递）。
     * 在创建 Entry Span 前调用，Entry Span 的父 SpanId 将指向上游服务的 Exit Span。
     */
    public static void setRemoteParentSpanId(String parentSpanId) {
        if (parentSpanId != null && !parentSpanId.isEmpty()) {
            REMOTE_PARENT_ID.set(parentSpanId);
        } else {
            REMOTE_PARENT_ID.remove();
        }
    }

    public static Span createEntrySpan(String operationName, String spanLayer) {
        String traceId = getOrCreateTraceId();
        String parentSpanId = peekSpanId();
        // 跨进程透传：优先使用上游服务的父 SpanId
        String remoteParent = REMOTE_PARENT_ID.get();
        if (remoteParent != null && !remoteParent.isEmpty()) {
            parentSpanId = remoteParent;
            REMOTE_PARENT_ID.remove();
        }
        Span span = new Span(traceId, parentSpanId, operationName, ApmConstants.SPAN_TYPE_ENTRY, spanLayer);
        pushSpan(span);
        return span;
    }

    public static Span createExitSpan(String operationName, String spanLayer, String peer) {
        String traceId = getOrCreateTraceId();
        String parentSpanId = peekSpanId();
        Span span = new Span(traceId, parentSpanId, operationName, ApmConstants.SPAN_TYPE_EXIT, spanLayer);
        span.setPeer(peer);
        pushSpan(span);
        return span;
    }

    public static Span createLocalSpan(String operationName) {
        String traceId = getOrCreateTraceId();
        String parentSpanId = peekSpanId();
        Span span = new Span(traceId, parentSpanId, operationName, ApmConstants.SPAN_TYPE_LOCAL, "");
        pushSpan(span);
        return span;
    }

    public static Span stopSpan() {
        Deque<Span> stack = SPAN_STACK.get();
        if (stack.isEmpty()) {
            return null;
        }
        Span span = stack.pop();
        span.finish();
        if (reporter != null) {
            reporter.report(span);
        }
        if (stack.isEmpty()) {
            TRACE_ID.remove();
        }
        return span;
    }

    public static Span activeSpan() {
        Deque<Span> stack = SPAN_STACK.get();
        return stack.peek();
    }

    /**
     * 检查 Span 栈中是否存在指定 operationName 的活跃 Span（从栈顶向下查找）。
     * 用于 JDBC 插件防重入：同一次执行链中嵌套触发的重复 DB 调用会被跳过。
     */
    public static boolean hasActiveSpanWithOpName(String operationName) {
        Deque<Span> stack = SPAN_STACK.get();
        for (Span span : stack) {
            if (span.getOperationName().equals(operationName)) {
                return true;
            }
        }
        return false;
    }

    public static String getTraceId() {
        return TRACE_ID.get();
    }

    public static void setTraceId(String traceId) {
        TRACE_ID.set(traceId);
    }

    public static int activeSpanCount() {
        return SPAN_STACK.get().size();
    }

    public static void clear() {
        SPAN_STACK.get().clear();
        TRACE_ID.remove();
    }

    // --- Private ---

    private static String getOrCreateTraceId() {
        String traceId = TRACE_ID.get();
        if (traceId == null) {
            traceId = UUID.randomUUID().toString().replace("-", "");
            TRACE_ID.set(traceId);
        }
        return traceId;
    }

    private static String peekSpanId() {
        Deque<Span> stack = SPAN_STACK.get();
        return stack.isEmpty() ? "" : stack.peek().getSpanId();
    }

    private static void pushSpan(Span span) {
        SPAN_STACK.get().push(span);
    }
}
