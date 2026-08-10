package com.apm.agent.plugin.jdbc;

import net.bytebuddy.asm.Advice;

/**
 * ByteBuddy Advice —— 拦截 PreparedStatement.execute*() 创建 Span 并上报
 * <p>
 * 通过反射访问 JdbcSqlHolder（agent classloader）和 TraceContext（shaded classloader），
 * 绕过跨 ClassLoader 引用限制。
 */
public class ExecuteAdvice {

    private static final String TC_CLASS = "com.apm.shaded.common.context.TraceContext";
    private static final String TC_CREATE_EXIT = "createExitSpan";
    private static final String TC_STOP = "stopSpan";
    private static final String TC_TAG = "tag";
    private static final String TC_ERROR = "errorOccurred";

    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static Object onEnter(
            @Advice.Origin("#m") String methodName,
            @Advice.Origin("#t") String className) {

        if (!methodName.startsWith("execute")) return null;

        String sql = getSql();
        String peer = getPeer();
        String opType = extractOp(sql);
        String operationName = opType + ":JDBC";

        try {
            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            Object span = tcClass.getMethod(TC_CREATE_EXIT, String.class, String.class, String.class)
                    .invoke(null, operationName, "DATABASE", peer);

            if (span != null) {
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "db.statement", sql != null ? sql : "");
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "db.type", extractDbType(peer));
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "jdbc.method", methodName);
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "db.peer", peer);
            }
            return span;
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    private static String extractOp(String sql) {
        if (sql == null) return "JDBC:EXECUTE";
        String u = sql.toUpperCase().trim();
        if (u.startsWith("SELECT")) return "JDBC:SELECT";
        if (u.startsWith("INSERT")) return "JDBC:INSERT";
        if (u.startsWith("UPDATE")) return "JDBC:UPDATE";
        if (u.startsWith("DELETE")) return "JDBC:DELETE";
        return "JDBC:EXECUTE";
    }

    /**
     * 获取数据库 peer 地址（从 DatabasePeerHolder 或回退到类名）
     */
    private static String getPeer() {
        try {
            Class<?> holder = Class.forName(
                    "com.apm.agent.plugin.jdbc.DatabasePeerHolder",
                    true, ClassLoader.getSystemClassLoader());
            String peer = (String) holder.getMethod("get").invoke(null);
            if (peer != null && !peer.isEmpty()) {
                return peer;
            }
        } catch (ReflectiveOperationException e) {
            // ignore
        }
        return "jdbc:unknown";
    }

    /**
     * 从 peer 地址推断数据库类型
     */
    private static String extractDbType(String peer) {
        if (peer == null) return "jdbc";
        String lower = peer.toLowerCase();
        if (lower.startsWith("jdbc:mysql") || lower.contains("mysql")) return "mysql";
        if (lower.startsWith("jdbc:postgresql") || lower.contains("postgres")) return "postgresql";
        if (lower.startsWith("jdbc:oracle") || lower.contains("oracle")) return "oracle";
        if (lower.startsWith("jdbc:sqlserver") || lower.contains("sqlserver")) return "sqlserver";
        if (lower.startsWith("jdbc:h2") || lower.contains("h2")) return "h2";
        if (lower.startsWith("jdbc:sqlite") || lower.contains("sqlite")) return "sqlite";
        if (lower.startsWith("jdbc:mariadb") || lower.contains("mariadb")) return "mariadb";
        return "jdbc";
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

            removeSql();
            removePeer();
        } catch (ReflectiveOperationException e) {
            // swallow
        }
    }

    private static String getSql() {
        try {
            Class<?> holder = Class.forName(
                    "com.apm.agent.plugin.jdbc.JdbcSqlHolder",
                    true, ClassLoader.getSystemClassLoader());
            return (String) holder.getMethod("get").invoke(null);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    private static void removeSql() {
        try {
            Class<?> holder = Class.forName(
                    "com.apm.agent.plugin.jdbc.JdbcSqlHolder",
                    true, ClassLoader.getSystemClassLoader());
            holder.getMethod("remove").invoke(null);
        } catch (ReflectiveOperationException e) {
            // swallow
        }
    }

    private static void removePeer() {
        try {
            Class<?> holder = Class.forName(
                    "com.apm.agent.plugin.jdbc.DatabasePeerHolder",
                    true, ClassLoader.getSystemClassLoader());
            holder.getMethod("remove").invoke(null);
        } catch (ReflectiveOperationException e) {
            // swallow
        }
    }
}
