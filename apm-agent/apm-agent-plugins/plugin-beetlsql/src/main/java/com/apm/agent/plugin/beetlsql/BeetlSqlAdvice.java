package com.apm.agent.plugin.beetlsql;

import com.apm.agent.util.AgentDebugLog;
import net.bytebuddy.asm.Advice;

/**
 * ByteBuddy Advice —— 织入 org.beetl.sql.ext.DebugInterceptor#before，创建 Exit Span。
 *
 * 关键设计：
 * 1. 使用 @Advice.This 获取 DebugInterceptor 实例（通过 systemClassLoader 加载的 agent 类，无跨加载器问题）
 * 2. 通过反射读取 executeContext / sqlResult 字段，避免在 Advice 字节码中直接引用 BeetlSQL 类
 * 3. 使用 BeetlSqlHolder（ThreadLocal）传递操作名，避免 @Advice.Enter 跨 ClassLoader 问题
 */
public class BeetlSqlAdvice {

    private static final String SPAN_LAYER_DATABASE = "DATABASE";
    private static final String TC_CLASS = "com.apm.shaded.common.context.TraceContext";
    private static final String TC_CREATE_EXIT = "createExitSpan";
    private static final String TC_STOP = "stopSpan";
    private static final String TAG = "tag";

    private static void debugLog(String msg) {
        AgentDebugLog.log(msg);
    }

    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static void onEnter(@Advice.Argument(0) Object interceptorContext,
                               @Advice.This Object interceptor,
                               @Advice.Origin("#m") String methodName) {
        debugLog("[DEBUG-BeetlSqlAdvice] >>> onEnter <<< method=" + methodName
                + " interceptorContext=" + (interceptorContext != null ? interceptorContext.getClass().getName() : "null"));
        // 真实的 sql 上下文来自 before(InterceptorContext) 方法参数，而非 interceptor 自身
        Object ctxObj = interceptorContext != null ? interceptorContext : interceptor;
        if (ctxObj == null) {
            debugLog("[DEBUG-BeetlSqlAdvice] ctx object is null");
            return;
        }
        try {
            // 反射读取 ctx.executeContext.sqlId
            String sqlId = readFieldChain(ctxObj, "executeContext", "sqlId");
            // 反射读取 ctx.executeContext.sqlResult.jdbcSql
            String jdbcSql = readFieldChain(ctxObj, "executeContext", "sqlResult", "jdbcSql");

            String operationName = (sqlId != null && !sqlId.isEmpty()) ? sqlId : methodName;
            debugLog("[DEBUG-BeetlSqlAdvice] sqlId=" + sqlId + " jdbcSql=" + jdbcSql + " opName=" + operationName);

            // 使用 systemClassLoader 加载 TraceContext（与 JDBC 插件一致）
            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            Object span = tcClass.getMethod(TC_CREATE_EXIT, String.class, String.class, String.class)
                    .invoke(null, operationName, SPAN_LAYER_DATABASE, "beetlsql");
            if (span != null) {
                span.getClass().getMethod(TAG, String.class, String.class)
                        .invoke(span, "db.type", "beetlsql");
                if (jdbcSql != null && !jdbcSql.isEmpty()) {
                    span.getClass().getMethod(TAG, String.class, String.class)
                            .invoke(span, "db.statement", jdbcSql);
                }
            }
            BeetlSqlHolder.setSpanOpName(operationName);
            debugLog("[DEBUG-BeetlSqlAdvice] span created: " + (span != null ? "yes" : "null"));
        } catch (Exception e) {
            debugLog("[DEBUG-BeetlSqlAdvice] onEnter ERROR: " + e.getClass().getSimpleName()
                    + " " + e.getMessage());
        }
    }

    @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class)
    public static void onExit(@Advice.Thrown Throwable thrown) {
        debugLog("[DEBUG-BeetlSqlAdvice] >>> onExit <<< thrown="
                + (thrown != null ? thrown.getClass().getSimpleName() : "null"));
        String opName = BeetlSqlHolder.getSpanOpName();
        if (opName == null) {
            debugLog("[DEBUG-BeetlSqlAdvice] onExit: opName null, skipping");
            return;
        }
        try {
            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            if (thrown != null) {
                tcClass.getMethod(TC_CREATE_EXIT, String.class, String.class, String.class)
                        .invoke(null, opName + ":ERROR", SPAN_LAYER_DATABASE, "beetlsql");
                tcClass.getMethod("errorOccurred", Throwable.class)
                        .invoke(null, thrown);
            }
            tcClass.getMethod(TC_STOP).invoke(null);
            debugLog("[DEBUG-BeetlSqlAdvice] span stopped, opName=" + opName);
        } catch (Exception e) {
            debugLog("[DEBUG-BeetlSqlAdvice] onExit ERROR: " + e.getClass().getSimpleName()
                    + " " + e.getMessage());
        } finally {
            BeetlSqlHolder.clear();
        }
    }

    private static String readFieldChain(Object obj, String... fieldNames) {
        Object current = obj;
        for (String fieldName : fieldNames) {
            if (current == null) return null;
            try {
                java.lang.reflect.Field f = current.getClass().getDeclaredField(fieldName);
                f.setAccessible(true);
                current = f.get(current);
            } catch (Exception ignored) {
                return null;
            }
        }
        return current != null ? current.toString() : null;
    }
}
