package com.apm.agent.plugin.httpclient;

import net.bytebuddy.asm.Advice;

/**
 * Apache HttpClient 4.x Advice —— 拦截 {@code InternalHttpClient.doExecute} / {@code AbstractHttpClient.doExecute}。
 * <p>
 * 在请求发出前：注入 X-APM-TraceId / X-APM-SpanId / X-APM-Service 请求头，
 * 并创建 HTTP Exit Span（peer = host:port）。请求完成后停止 Span。
 * <p>
 * 参数均以 Object 反射访问，避免 Advice 内联后直接引用 agent 类导致 ClassCastException。
 */
public class ApacheHttpAdvice {

    private static final String TC_CLASS = "com.apm.shaded.common.context.TraceContext";
    private static final String TC_CREATE_EXIT = "createExitSpan";
    private static final String TC_STOP = "stopSpan";
    private static final String TC_TAG = "tag";
    private static final String TC_GET_TRACE_ID = "getTraceId";
    private static final String TC_ACTIVE = "activeSpan";
    private static final String TAG_ERROR = "errorOccurred";

    private static final String HEADER_TRACE_ID = "X-APM-TraceId";
    private static final String HEADER_SPAN_ID = "X-APM-SpanId";
    private static final String HEADER_SERVICE = "X-APM-Service";

    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static Object onEnter(@Advice.Argument(0) Object host,
                                 @Advice.Argument(1) Object request) {
        try {
            if (request == null) return null;
            Class<?> req = request.getClass();
            String method = (String) req.getMethod("getRequestLine").invoke(request);
            String uri = (String) req.getMethod("getRequestLine").invoke(request);
            // requestLine 形如 "GET /api/foo HTTP/1.1"
            String op = extractOperation(method, uri);

            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            String traceId = (String) tcClass.getMethod(TC_GET_TRACE_ID).invoke(null);
            String spanId = "";
            Object active = tcClass.getMethod(TC_ACTIVE).invoke(null);
            if (active != null) {
                spanId = (String) active.getClass().getMethod("getSpanId").invoke(active);
            }

            // 注入请求头：traceId / spanId / service
            String service = getServiceName();
            if (traceId != null && !traceId.isEmpty()) {
                req.getMethod("setHeader", String.class, String.class)
                        .invoke(request, HEADER_TRACE_ID, traceId);
            }
            if (spanId != null && !spanId.isEmpty()) {
                req.getMethod("setHeader", String.class, String.class)
                        .invoke(request, HEADER_SPAN_ID, spanId);
            }
            if (service != null && !service.isEmpty()) {
                req.getMethod("setHeader", String.class, String.class)
                        .invoke(request, HEADER_SERVICE, service);
            }

            String peer = extractPeer(host);
            Object span = tcClass.getMethod(TC_CREATE_EXIT, String.class, String.class, String.class)
                    .invoke(null, op, "HTTP", peer);
            if (span != null) {
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "http.method", op);
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "http.peer", peer);
            }
            return span;
        } catch (Throwable t) {
            return null;
        }
    }

    @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class)
    public static void onExit(@Advice.Enter Object span,
                              @Advice.Thrown Throwable thrown,
                              @Advice.Argument(1) Object request,
                              @Advice.Return Object response) {
        if (span == null) return;
        try {
            if (thrown != null) {
                span.getClass().getMethod(TAG_ERROR, Throwable.class).invoke(span, thrown);
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "error.kind", thrown.getClass().getSimpleName());
            } else if (response != null) {
                Object statusLine = response.getClass().getMethod("getStatusLine").invoke(response);
                int status = (Integer) statusLine.getClass().getMethod("getStatusCode").invoke(statusLine);
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "http.status_code", String.valueOf(status));
                if (status >= 500) {
                    span.getClass().getMethod(TC_TAG, String.class, String.class)
                            .invoke(span, "error", "true");
                }
            }
            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            tcClass.getMethod(TC_STOP).invoke(null);
        } catch (Throwable t) {
            // swallow
        }
    }

    /**
     * 从 requestLine（如 "GET /api/foo HTTP/1.1"）提取操作名 "HTTP GET /api/foo"。
     */
    public static String extractOperation(String requestLine, String any) {
        if (requestLine == null || requestLine.isEmpty()) return "HTTP";
        String line = requestLine.trim();
        int sp = line.indexOf(' ');
        if (sp < 0) return "HTTP " + line;
        String method = line.substring(0, sp);
        String rest = line.substring(sp + 1);
        String path = rest;
        int sp2 = rest.indexOf(' ');
        if (sp2 > 0) path = rest.substring(0, sp2);
        return "HTTP " + method + " " + path;
    }

    /**
     * 从 HttpHost 提取 peer（host:port）。
     */
    public static String extractPeer(Object host) {
        if (host == null) return "http";
        try {
            String hostName = (String) host.getClass().getMethod("getHostName").invoke(host);
            int port = (Integer) host.getClass().getMethod("getPort").invoke(host);
            if (port < 0) port = 80;
            return hostName + ":" + port;
        } catch (Throwable t) {
            return "http";
        }
    }

    public static String getServiceName() {
        try {
            Class<?> holder = Class.forName(
                    "com.apm.agent.plugin.httpclient.HttpTraceHolder",
                    true, ClassLoader.getSystemClassLoader());
            return (String) holder.getMethod("getServiceName").invoke(null);
        } catch (Throwable t) {
            return "unknown-service";
        }
    }
}
