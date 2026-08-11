package com.apm.agent.plugin.log4j2;

import com.apm.agent.context.Log4j2TraceCache;
import com.apm.agent.util.AgentDebugLog;
import net.bytebuddy.asm.Advice;

/**
 * Log4j2 Advice —— 织入 org.apache.logging.log4j.core.config.LoggerConfig#log(LogEvent)。
 * <p>
 * 全部通过反射访问，避免 Advice 内联到应用类后直接引用 log4j / shaded 类型引发 ClassCastException
 * 或 NoClassDefFoundError；所有路径日志写入 AgentDebugLog（apm.debug.log），异常不抛出且被记录。
 */
public class Log4j2Advice {

    private static final String TC_CLASS = "com.apm.shaded.common.context.TraceContext";
    private static final String TC_ACTIVE = "activeSpan";
    private static final String TC_GET_TRACE_ID = "getTraceId";
    private static final String TAG = "tag";
    private static final String ERROR_METHOD = "errorOccurred";

    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static void onEnter(@Advice.Origin String origin, @Advice.Argument(0) Object logEvent) {
        if (logEvent == null) {
            return;
        }
        try {
            AgentDebugLog.log("[DEBUG-Log4j2Advice] ENTER via " + origin);

            String level = String.valueOf(call(logEvent, "getLevel"));
            String logger = toStringSafe(call(logEvent, "getLoggerName"));
            String thread = toStringSafe(call(logEvent, "getThreadName"));

            String message = readMessage(logEvent);
            String throwable = readThrowable(logEvent);

            String contextTraceId = (String) readContextData(logEvent, "traceId");
            String contextSpanId = (String) readContextData(logEvent, "spanId");
            if ((contextTraceId == null || contextTraceId.isEmpty()) && threadContextGet("traceId") != null) {
                contextTraceId = threadContextGet("traceId");
            }

            String spanId = null;
            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            // 统一使用 agent TraceContext 生成的 32 位 UUID traceId，与链路追踪一致。
            // 优先取活跃上下文；span 停止后（如容器层 ERROR 日志发生在 onExit 之后）ERROR
            // 与 INFO 同线程，回退到本线程最近一次记录的 traceId，保证同请求日志一致。
            String agentTraceId = (String) tcClass.getMethod(TC_GET_TRACE_ID).invoke(null);
            String traceId = null;
            if (agentTraceId != null && !agentTraceId.isEmpty()) {
                Log4j2TraceCache.set(agentTraceId);
                traceId = agentTraceId;
            } else {
                String last = Log4j2TraceCache.get();
                if (last != null && isUuidHex(last)) {
                    traceId = last;
                } else if (contextTraceId != null && !contextTraceId.isEmpty()) {
                    traceId = contextTraceId;
                }
            }
            // 统一 UUID 格式：非 32 位十六进制（可能为应用自身的雪花/数字 traceId）则置空，避免与链路追踪不一致
            if (traceId != null && !traceId.isEmpty() && !isUuidHex(traceId)) {
                traceId = null;
            }
            AgentDebugLog.log("[DEBUG-Log4j2Advice] src agent=" + agentTraceId
                    + " ctx=" + contextTraceId + " -> traceId=" + traceId);
            Object span = tcClass.getMethod(TC_ACTIVE).invoke(null);
            if (span != null) {
                spanId = (String) span.getClass().getMethod("getSpanId").invoke(span);
            }
            if ((spanId == null || spanId.isEmpty()) && contextSpanId != null && !contextSpanId.isEmpty()) {
                spanId = contextSpanId;
            }
            AgentDebugLog.log("[DEBUG-Log4j2Advice] captured level=" + level
                    + " logger=" + logger + " thread=" + thread
                    + " traceId=" + traceId + " spanId=" + spanId
                    + " msg=" + truncate(message, 80));

            Log4j2SqlWriter.record(level, logger, thread, traceId, spanId, message, throwable);
            AgentDebugLog.log("[DEBUG-Log4j2Advice] record done");

            if (span != null) {
                span.getClass().getMethod(TAG, String.class, String.class)
                        .invoke(span, "log.level", level);
                span.getClass().getMethod(TAG, String.class, String.class)
                        .invoke(span, "log.message", truncate(message, 500));
                if (throwable != null && !throwable.isEmpty()) {
                    Object thrown = readThrownObj(logEvent);
                    if (thrown instanceof Throwable) {
                        span.getClass().getMethod(ERROR_METHOD, Throwable.class).invoke(span, (Throwable) thrown);
                    } else {
                        span.getClass().getMethod(TAG, String.class, String.class)
                                .invoke(span, "log.throwable", truncate(throwable, 1000));
                    }
                }
            }

            Log4j2ReporterHolder.report(span, traceId, spanId, level, logger, thread, message, throwable);
            AgentDebugLog.log("[DEBUG-Log4j2Advice] report done");
        } catch (Throwable t) {
            AgentDebugLog.log("[DEBUG-Log4j2Advice] ERROR: " + t);
        }
    }

    public static Object readContextData(Object logEvent, String key) {
        try {
            Object ctx = call(logEvent, "getContextData");
            if (ctx != null) {
                Object value = ctx.getClass().getMethod("getValue", String.class).invoke(ctx, key);
                if (value != null) {
                    return value;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Object map = call(logEvent, "getContextMap");
            if (map instanceof java.util.Map) {
                return ((java.util.Map<?, ?>) map).get(key);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static String readMessage(Object logEvent) {
        try {
            Object message = call(logEvent, "getMessage");
            if (message == null) {
                return null;
            }
            Object formatted = call(message, "getFormattedMessage");
            return formatted != null ? formatted.toString() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    public static String readThrowable(Object logEvent) {
        Object thrown = readThrownObj(logEvent);
        if (thrown instanceof Throwable) {
            java.io.StringWriter sw = new java.io.StringWriter();
            java.io.PrintWriter pw = new java.io.PrintWriter(sw);
            ((Throwable) thrown).printStackTrace(pw);
            pw.flush();
            return sw.toString();
        }
        return null;
    }

    public static Object readThrownObj(Object logEvent) {
        try {
            return logEvent.getClass().getMethod("getThrown").invoke(logEvent);
        } catch (Throwable t) {
            return null;
        }
    }

    public static Object call(Object target, String method) {
        try {
            if (target == null) {
                return null;
            }
            return target.getClass().getMethod(method).invoke(target);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 从当前线程的 log4j2 ThreadContext 读取键值（LogEvent 快照可能不含 MDC 时兜底）。 */
    public static String threadContextGet(String key) {
        try {
            Class<?> tc = Class.forName("org.apache.logging.log4j.ThreadContext", false,
                    Thread.currentThread().getContextClassLoader());
            Object v = tc.getMethod("get", String.class).invoke(null, key);
            return v != null ? v.toString() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    public static String toStringSafe(Object o) {
        return o != null ? o.toString() : null;
    }

    public static String truncate(String s, int len) {
        if (s == null) {
            return null;
        }
        return s.length() <= len ? s : s.substring(0, len) + "...";
    }

    /** 判断是否为 32 位十六进制（agent 统一 UUID 格式，不含横线）。 */
    public static boolean isUuidHex(String s) {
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