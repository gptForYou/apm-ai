package com.apm.agent.plugin.jdbc;

import net.bytebuddy.asm.Advice;

/**
 * ByteBuddy Advice —— 拦截 {@code Statement.executeQuery(String) / executeUpdate(String)}
 * 创建 Span 并上报（SQL 直接作为方法参数传入，无需通过 JdbcSqlHolder）。
 * <p>
 * 用于补全 JDBC {@code Statement} 路径的追踪（PreparedStatement 路径由 ExecuteAdvice 负责）。
 */
public class StatementExecuteAdvice {

    private static final String TC_CLASS = "com.apm.shaded.common.context.TraceContext";
    private static final String TC_CREATE_EXIT = "createExitSpan";
    private static final String TC_STOP = "stopSpan";
    private static final String TC_TAG = "tag";
    private static final String TC_ERROR = "errorOccurred";

    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static Object onEnter(
            @Advice.Origin("#m") String methodName,
            @Advice.This Object statement,
            @Advice.Argument(0) String sql) {

        if (sql == null) return null;

        try {
            String peer = ExecuteAdvice.getPeer(statement);
            String opType = ExecuteAdvice.extractOp(sql);
            String dbType = ExecuteAdvice.capFirst(ExecuteAdvice.extractDbType(statement, peer));
            String operationName = dbType + "/" + opType + "/JDBC";

            boolean dup = ExecuteAdvice.isDuplicateDbSpan(operationName, sql);
            if (dup) {
                return null;
            }

            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            Object span = tcClass.getMethod(TC_CREATE_EXIT, String.class, String.class, String.class)
                    .invoke(null, operationName, "DATABASE", peer);

            if (span != null) {
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "db.statement", PrepareStatementAdvice.truncate(sql));
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "db.type", ExecuteAdvice.extractDbType(statement, peer));
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "jdbc.method", methodName);
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "db.peer", peer);
                String instance = ExecuteAdvice.extractDbInstance(statement, peer);
                if (instance != null) {
                    span.getClass().getMethod(TC_TAG, String.class, String.class)
                            .invoke(span, "db.instance", instance);
                }
            }
            return span;
        } catch (ReflectiveOperationException e) {
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class)
    public static void onExit(
            @Advice.Enter Object span,
            @Advice.Thrown Throwable thrown) {

        if (span == null) return;

        try {
            if (thrown != null) {
                span.getClass().getMethod(TC_ERROR, Throwable.class)
                        .invoke(span, thrown);
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "error.kind", thrown.getClass().getSimpleName());
            }

            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            tcClass.getMethod(TC_STOP).invoke(null);
        } catch (ReflectiveOperationException e) {
            // swallow
        }
    }
}
