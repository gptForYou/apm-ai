package com.apm.agent.plugin.httpclient;

import net.bytebuddy.asm.Advice;

/**
 * JDK HttpURLConnection 注入 Advice —— 拦截 {@code setRequestMethod(String)}。
 * <p>
 * RestTemplate(SimpleBufferingClientHttpRequest) 执行顺序：setFixedLengthStreamingMode →
 * setRequestMethod → 逐个 setRequestProperty(业务头) → getResponseCode() → 连接建立并发请求。
 * 因此 {@code setRequestMethod} 是最后一个连接建立前必然触发的钩子：此处 setRequestProperty
 * 不会抛 IllegalStateException("Already connected")，注入的头保存在 currentRequestProperties
 * 中随请求发送。而 getInputStream 触发时连接已建立且请求已发出，注入无效。
 * <p>
 * 同时在此创建 Exit Span（父 = 当前活跃 Entry/Local Span），并把 X-APM-SpanId 传为
 * 【Exit Span 自身 SpanId】，使下游 Entry 的父 SpanId 正确指向本服务的 Exit Span。
 * Exit Span 存入 {@link HttpTraceHolder#getActiveSpans()}（connection -> span）；
 * 后续 getInputStream/getOutputStream 的 {@link HttpUrlConnectionAdvice} 从该表取出并在
 * onExit 停止，避免重复创建。
 * <p>
 * 目标类由 Bootstrap ClassLoader 加载：Advice 内联代码【禁止】直接引用任何 agent 类
 * （含本 Advice 的静态方法/字段），全部使用 Class.forName + 反射，辅助逻辑内联展开。
 */
public class HttpUrlConnectionInjectAdvice {

    private static final String TC_CLASS = "com.apm.shaded.common.context.TraceContext";
    private static final String TC_GET_TRACE_ID = "getTraceId";
    private static final String TC_CREATE_EXIT = "createExitSpan";
    private static final String TC_TAG = "tag";

    private static final String HOLDER_CLASS = "com.apm.agent.plugin.httpclient.HttpTraceHolder";
    private static final String HOLDER_GET_INJECTED = "getInjected";

    private static final String HEADER_TRACE_ID = "X-APM-TraceId";
    private static final String HEADER_SPAN_ID = "X-APM-SpanId";
    private static final String HEADER_SERVICE = "X-APM-Service";

    private static final String DEBUG_LOG_CLASS = "com.apm.agent.util.AgentDebugLog";

    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static void onEnter(@Advice.This Object connection) {
        if (connection == null) return;
        try {
            // 反射读取 per-connection 注入标识（防递归重入）
            java.util.Map<Object, Object> injected = null;
            try {
                Class<?> holder = Class.forName(HOLDER_CLASS, true, ClassLoader.getSystemClassLoader());
                injected = (java.util.Map<Object, Object>) holder.getMethod(HOLDER_GET_INJECTED).invoke(null);
            } catch (Throwable t) {
                return;
            }
            if (injected.containsKey(connection)) return;
            injected.put(connection, java.lang.Boolean.TRUE);

            // 反射读取当前链路上下文
            Class<?> tcClass;
            try {
                tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            } catch (Throwable t) {
                return;
            }
            String traceId;
            try {
                traceId = (String) tcClass.getMethod(TC_GET_TRACE_ID).invoke(null);
            } catch (Throwable t) {
                traceId = null;
            }
            if (traceId == null || traceId.isEmpty()) return;

            // service 名
            String service = "unknown-service";
            try {
                Class<?> holder = Class.forName(HOLDER_CLASS, true, ClassLoader.getSystemClassLoader());
                Object sv = holder.getMethod("getServiceName").invoke(null);
                if (sv != null) service = (String) sv;
            } catch (Throwable ignored) {
            }

            // 反射读取 url / method（仅 JDK 类型）
            Class<?> c = connection.getClass();
            java.net.URL url = null;
            String method = "GET";
            try {
                url = (java.net.URL) c.getMethod("getURL").invoke(connection);
            } catch (Throwable ignored) {
            }
            try {
                method = (String) c.getMethod("getRequestMethod").invoke(connection);
            } catch (Throwable ignored) {
            }

            // 创建 Exit Span（父 = 当前活跃 Span），父 SpanId 即为本调用在链路中的出口 SpanId
            Object span = null;
            try {
                int p = url == null ? -1 : url.getPort();
                int port = p < 0 ? (url != null && url.getProtocol() != null
                        && url.getProtocol().equalsIgnoreCase("https") ? 443 : 80) : p;
                String peer = (url == null ? "unknown" : url.getHost()) + ":" + port;
                String path = url == null ? "/" : url.getPath();
                if (path == null || path.isEmpty()) path = "/";
                String op = "HTTP " + method + " " + path;
                span = tcClass.getMethod(TC_CREATE_EXIT, String.class, String.class, String.class)
                        .invoke(null, op, "HTTP", peer);
                if (span != null) {
                    span.getClass().getMethod(TC_TAG, String.class, String.class)
                            .invoke(span, "http.method", method);
                    span.getClass().getMethod(TC_TAG, String.class, String.class)
                            .invoke(span, "http.url", url == null ? "" : url.toString());
                    // 存入 connection -> span 表，getInputStream/getOutputStream onExit 负责 stop
                    Class<?> holder = Class.forName(HOLDER_CLASS, true, ClassLoader.getSystemClassLoader());
                    ((java.util.Map<Object, Object>) holder.getMethod("getActiveSpans").invoke(null))
                            .put(connection, span);
                }
            } catch (Throwable ignored) {
            }

            // 注入请求头：X-APM-SpanId 传 Exit Span 自身 SpanId
            String spanId = null;
            try {
                spanId = span == null ? null : (String) span.getClass().getMethod("getSpanId").invoke(span);
            } catch (Throwable ignored) {
            }
            java.lang.StringBuilder log = new java.lang.StringBuilder();
            try {
                java.lang.reflect.Method setProp = c.getMethod("setRequestProperty", String.class, String.class);
                setProp.invoke(connection, HEADER_TRACE_ID, traceId);
                if (spanId != null && !spanId.isEmpty()) {
                    setProp.invoke(connection, HEADER_SPAN_ID, spanId);
                }
                setProp.invoke(connection, HEADER_SERVICE, service);
                log.append("inject=ok,t=").append(traceId);
            } catch (Throwable e) {
                Object cause = e.getCause();
                log.append("inject=FAIL,")
                        .append(cause != null ? cause.getClass().getSimpleName() : e.getClass().getSimpleName());
            }
            try {
                Class<?> dcl = Class.forName(DEBUG_LOG_CLASS, true, ClassLoader.getSystemClassLoader());
                dcl.getMethod("log", String.class).invoke(null, "[HttpUrlInject] " + log.toString());
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            // 注入失败静默处理，不影响业务请求
        }
    }
}