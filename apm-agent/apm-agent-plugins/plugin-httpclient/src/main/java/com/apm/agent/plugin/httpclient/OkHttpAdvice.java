package com.apm.agent.plugin.httpclient;

import net.bytebuddy.asm.Advice;

/**
 * OkHttp 3.x/4.x Advice：
 * <ul>
 *   <li>{@code OkHttpClient.newCall(Request)} —— 变异参数注入 X-APM-* 请求头（sync/async 都覆盖）。
 *       利用 {@code Request.newBuilder()} 复制原请求并追加请求头，再 build 替换参数（Request 不可变）。</li>
 *   <li>{@code RealCall.execute()} —— 同步调用，创建 HTTP Exit Span。</li>
 * </ul>
 * 异步 enqueue 仅注入请求头（span 生命周期跨线程管理较复杂，暂不包裹，后续可扩展）。
 */
public class OkHttpAdvice {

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

    /**
     * newCall 入口：用注入请求头后的 Request 替换原参数。
     */
    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static void injectHeaders(@Advice.Argument(value = 0, readOnly = false) Object request) {
        try {
            if (request == null) return;
            Class<?> req = request.getClass();
            Class<?> builderClass = Class.forName("okhttp3.Request$Builder", false, Thread.currentThread().getContextClassLoader());
            Object builder = req.getMethod("newBuilder").invoke(request);

            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            String traceId = (String) tcClass.getMethod(TC_GET_TRACE_ID).invoke(null);
            String spanId = "";
            Object active = tcClass.getMethod(TC_ACTIVE).invoke(null);
            if (active != null) {
                spanId = (String) active.getClass().getMethod("getSpanId").invoke(active);
            }
            boolean injected = false;
            if (traceId != null && !traceId.isEmpty()) {
                builder = builderClass.getMethod("removeHeader", String.class).invoke(builder, HEADER_TRACE_ID);
                builder = builderClass.getMethod("addHeader", String.class, String.class).invoke(builder, HEADER_TRACE_ID, traceId);
                injected = true;
            }
            if (spanId != null && !spanId.isEmpty()) {
                builder = builderClass.getMethod("removeHeader", String.class).invoke(builder, HEADER_SPAN_ID);
                builder = builderClass.getMethod("addHeader", String.class, String.class).invoke(builder, HEADER_SPAN_ID, spanId);
                injected = true;
            }
            String service = getServiceName();
            if (service != null && !service.isEmpty()) {
                builder = builderClass.getMethod("removeHeader", String.class).invoke(builder, HEADER_SERVICE);
                builder = builderClass.getMethod("addHeader", String.class, String.class).invoke(builder, HEADER_SERVICE, service);
                injected = true;
            }
            if (injected) {
                Object newRequest = builderClass.getMethod("build").invoke(builder);
                if (newRequest != null) {
                    request = newRequest;
                }
            }
        } catch (ReflectiveOperationException e) {
            // swallow
        }
    }

    /**
     * 同步 execute() 入口：创建 Exit Span。
     */
    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static Object onEnter(@Advice.This Object call) {
        try {
            if (call == null) return null;
            Object request = call.getClass().getMethod("request").invoke(call);
            Object url = request.getClass().getMethod("url").invoke(request);

            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            String op = "HTTP " + request.getClass().getMethod("method").invoke(request) + " " + extractPath(url);
            String peer = extractHost(url) + ":" + extractPort(url);
            Object span = tcClass.getMethod(TC_CREATE_EXIT, String.class, String.class, String.class)
                    .invoke(null, op, "HTTP", peer);
            if (span != null) {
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
                              @Advice.Return Object response) {
        if (span == null) return;
        try {
            if (thrown != null) {
                span.getClass().getMethod(TAG_ERROR, Throwable.class).invoke(span, thrown);
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "error.kind", thrown.getClass().getSimpleName());
            } else if (response != null) {
                int code = (Integer) response.getClass().getMethod("code").invoke(response);
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "http.status_code", String.valueOf(code));
                if (code >= 500) {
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

    private static String extractHost(Object httpUrl) {
        try {
            return (String) httpUrl.getClass().getMethod("host").invoke(httpUrl);
        } catch (Throwable t) {
            return "http";
        }
    }

    private static int extractPort(Object httpUrl) {
        try {
            return (Integer) httpUrl.getClass().getMethod("port").invoke(httpUrl);
        } catch (Throwable t) {
            return 80;
        }
    }

    private static String extractPath(Object httpUrl) {
        try {
            String encoded = (String) httpUrl.getClass().getMethod("encodedPath").invoke(httpUrl);
            return encoded != null && !encoded.isEmpty() ? encoded : "/";
        } catch (Throwable t) {
            return "/";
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