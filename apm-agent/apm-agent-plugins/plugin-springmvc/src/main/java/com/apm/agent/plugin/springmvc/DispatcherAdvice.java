package com.apm.agent.plugin.springmvc;

import net.bytebuddy.asm.Advice;

/**
 * ByteBuddy Advice —— 织入 DispatcherServlet.doDispatch 前后
 * <p>
 * Advice 参数使用 Object，通过反射读取 HttpServletRequest/HttpServletResponse 属性。
 * 原因：Advice 类由 Agent ClassLoader 加载，其编译期的 HttpServletRequest/HttpServletResponse
 * 与目标 JVM 中 Tomcat 提供的 Servlet 类型 ClassLoader 不同，直接引用会导致 ClassCastException。
 * <p>
 * 对 TraceContext/Span/ApmConstants 一律使用 {@code Class.forName(...)} + 反射访问（shaded 包名），
 * 避免 advice 内联到应用类后，字节码直接引用 agent 独有的 com.apm.shaded.* 类而引发 NoClassDefFoundError。
 */
public class DispatcherAdvice {

    private static final String LAYER_HTTP = "HTTP";
    private static final String HEADER_TRACE_ID = "X-APM-TraceId";
    private static final String MDC_KEY = "traceId";

    private static final String TC_CLASS = "com.apm.shaded.common.context.TraceContext";
    private static final String TC_CREATE_ENTRY = "createEntrySpan";
    private static final String TC_ACTIVE = "activeSpan";
    private static final String TC_STOP = "stopSpan";
    private static final String TC_GET_TRACE_ID = "getTraceId";
    private static final String TC_SET_TRACE_ID = "setTraceId";
    private static final String TAG = "tag";

    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static void onEnter(@Advice.Argument(0) Object request) {
        if (request == null) return;
        com.apm.agent.util.AgentDebugLog.log("[DEBUG-SpringMvc] onEnter called uri=" + request.toString());
        try {
            Class<?> req = request.getClass();
            String uri = (String) req.getMethod("getRequestURI").invoke(request);
            String method = (String) req.getMethod("getMethod").invoke(request);
            StringBuffer urlBuf = (StringBuffer) req.getMethod("getRequestURL").invoke(request);
            String query = (String) req.getMethod("getQueryString").invoke(request);

            // 跨进程透传：先应用上游 traceId，再创建 entry span，保证 span 与 TRACE_ID 一致
            String headerTraceId = (String) req.getMethod("getHeader", String.class)
                    .invoke(request, HEADER_TRACE_ID);
            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            if (headerTraceId != null && !headerTraceId.isEmpty() && isUuidHex(headerTraceId)) {
                tcClass.getMethod(TC_SET_TRACE_ID, String.class).invoke(null, headerTraceId);
            }

            Object span = tcClass.getMethod(TC_CREATE_ENTRY, String.class, String.class)
                    .invoke(null, uri != null ? uri : "/unknown", LAYER_HTTP);
            if (span != null) {
                span.getClass().getMethod(TAG, String.class, String.class)
                        .invoke(span, "http.method", method != null ? method : "GET");
                span.getClass().getMethod(TAG, String.class, String.class)
                        .invoke(span, "http.url", urlBuf != null ? urlBuf.toString() : "");
                span.getClass().getMethod(TAG, String.class, String.class)
                        .invoke(span, "http.query", query != null ? query : "");
            }

            // 自动注入 MDC，使 log4j2.xml 的 %X{traceId} 能输出链路 traceId。
            // 先清掉线程残留的旧 traceId（线程池复用），再写入本次链路值。
            String traceId = (String) tcClass.getMethod(TC_GET_TRACE_ID).invoke(null);
            if (traceId != null && !traceId.isEmpty()) {
                mdcRemove(MDC_KEY);
                mdcPut(MDC_KEY, traceId);
            }
        } catch (ReflectiveOperationException | NoClassDefFoundError | NoSuchMethodError e) {
            com.apm.agent.util.AgentDebugLog.log("[DEBUG-SpringMvc] onEnter error: " + e);
        }
    }

    @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class)
    public static void onExit(@Advice.Argument(0) Object request,
                              @Advice.Argument(1) Object response,
                              @Advice.Thrown Throwable thrown) {
        try {
            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            Object span = tcClass.getMethod(TC_ACTIVE).invoke(null);
            if (span == null) return;

            if (response != null) {
                int status = (Integer) response.getClass().getMethod("getStatus").invoke(response);
                span.getClass().getMethod(TAG, String.class, String.class)
                        .invoke(span, "http.status_code", String.valueOf(status));
                if (thrown != null) {
                    span.getClass().getMethod("errorOccurred", Throwable.class).invoke(span, thrown);
                } else if (status >= 500) {
                    span.getClass().getMethod(TAG, String.class, String.class)
                            .invoke(span, "error", "true");
                }
            }
            tcClass.getMethod(TC_STOP).invoke(null);
            // 注意：此处不清除 MDC。doDispatch 抛出异常时，异常会被 Tomcat 的
            // StandardWrapperValve 在更外层栈帧捕获并打印 ERROR 日志（Servlet.service() threw exception），
            // 该日志发生在 onExit 之后。若在此立即 mdcRemove，那类容器层错误日志将丢失 traceId。
            // 线程池复用导致的旧值残留由下一次请求 onEnter 前先 mdcRemove 再写入来规避。
        } catch (ReflectiveOperationException | NoClassDefFoundError | NoSuchMethodError ignored) {
            // 静默失败，不影响业务
        }
    }

    /** 写入 MDC：优先 slf4j，其次 log4j2 ThreadContext（应用 TCCL 反射）。 */
    private static void mdcPut(String key, String value) {
        String result = "both-fail";
        try {
            Class<?> mdc = Class.forName("org.slf4j.MDC", false, Thread.currentThread().getContextClassLoader());
            mdc.getMethod("put", String.class, String.class).invoke(null, key, value);
            result = "slf4j-ok";
        } catch (Throwable ignored) {
        }
        try {
            Class<?> ctx = Class.forName("org.apache.logging.log4j.ThreadContext", false,
                    Thread.currentThread().getContextClassLoader());
            ctx.getMethod("put", String.class, String.class).invoke(null, key, value);
            result = result + " log4j-ok";
        } catch (Throwable ignored) {
            result = result + " log4j-fail";
        }
        com.apm.agent.util.AgentDebugLog.log("[DEBUG-SpringMvc] mdcPut " + key + "=" + value + " -> " + result);
    }

    /** 移除 MDC 键，与 {@link #mdcPut} 对称。 */
    private static void mdcRemove(String key) {
        try {
            Class<?> mdc = Class.forName("org.slf4j.MDC", false, Thread.currentThread().getContextClassLoader());
            mdc.getMethod("remove", String.class).invoke(null, key);
            return;
        } catch (Throwable ignored) {
        }
        try {
            Class<?> ctx = Class.forName("org.apache.logging.log4j.ThreadContext", false,
                    Thread.currentThread().getContextClassLoader());
            ctx.getMethod("remove", String.class).invoke(null, key);
        } catch (Throwable ignored) {
        }
    }

    /** 判断是否为 32 位十六进制（agent 统一 UUID 格式）。 */
    private static boolean isUuidHex(String s) {
        if (s == null || s.length() != 32) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F'))) {
                return false;
            }
        }
        return true;
    }
}