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
            @Advice.Origin("#t") String className,
            @Advice.This Object statement) {

        System.out.println("[DEBUG-JDBC-Exec] ENTER method=" + methodName + " class=" + className);
        if (!methodName.startsWith("execute")) {
            System.out.println("[DEBUG-JDBC-Exec] skip method=" + methodName);
            return null;
        }

        String sql = getSql();
        String peer = getPeer(statement);
        System.out.println("[DEBUG-JDBC-Exec] got sql=" + sql + " peer=" + peer);
        String opType = extractOp(sql);
        String operationName = opType + ":JDBC";
        System.out.println("[DEBUG-JDBC-Exec] onEnter className=" + className + " method=" + methodName
                + " sql=" + sql + " peer=" + peer);

        try {
            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            Object span = tcClass.getMethod(TC_CREATE_EXIT, String.class, String.class, String.class)
                    .invoke(null, operationName, "DATABASE", peer);
            System.out.println("[DEBUG-JDBC-Exec] createExitSpan returned=" + span + " tc=" + tcClass.getName());

            if (span != null) {
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "db.statement", sql != null ? sql : "");
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "db.type", extractDbType(peer));
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "jdbc.method", methodName);
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "db.peer", peer);
                String instance = extractDbInstance(peer);
                if (instance != null) {
                    span.getClass().getMethod(TC_TAG, String.class, String.class)
                            .invoke(span, "db.instance", instance);
                }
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
     * 获取数据库 peer 地址
     * <p>
     * 优先从 DatabasePeerHolder（连接建立时捕获）读取；若为空（例如连接池线程与
     * 执行线程不同，ThreadLocal 未传播），则回退到从 Statement 关联的 Connection
     * 元数据中提取。
     */
    private static String getPeer(Object statement) {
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

        if (statement instanceof java.sql.Statement) {
            try {
                java.sql.Connection conn = ((java.sql.Statement) statement).getConnection();
                if (conn != null) {
                    String url = conn.getMetaData().getURL();
                    if (url != null && !url.isEmpty()) {
                        String peer = extractPeerFromUrl(url);
                        if (peer != null && !peer.isEmpty()) {
                            return peer;
                        }
                    }
                }
            } catch (Throwable t) {
                // ignore
            }
        }
        return "jdbc:unknown";
    }

    /**
     * 从 JDBC URL 提取 peer（mysql/h2 返回带类型前缀的格式，便于拓扑识别数据库类型）。
     */
    private static String extractPeerFromUrl(String url) {
        if (url == null) return null;
        String lower = url.toLowerCase();
        if (lower.startsWith("jdbc:mysql:") || lower.startsWith("jdbc:mariadb:")) {
            return extractHostPort(url);
        }
        if (lower.startsWith("jdbc:h2:")) {
            return "h2:" + url.substring("jdbc:h2:".length());
        }
        if (lower.startsWith("jdbc:postgresql:") || lower.startsWith("jdbc:sqlserver:")) {
            return extractHostPort(url);
        }
        if (lower.startsWith("jdbc:sqlite:")) {
            return "sqlite:" + url.substring("jdbc:sqlite:".length());
        }
        return url;
    }

    private static String extractHostPort(String url) {
        int schemeEnd = url.indexOf("://");
        if (schemeEnd < 0) return url;
        String afterScheme = url.substring(schemeEnd + 3);
        int atIndex = afterScheme.indexOf('@');
        if (atIndex >= 0) afterScheme = afterScheme.substring(atIndex + 1);
        int slashIndex = afterScheme.indexOf('/');
        int questionIndex = afterScheme.indexOf('?');
        int endIndex = afterScheme.length();
        if (slashIndex > 0) endIndex = Math.min(endIndex, slashIndex);
        if (questionIndex > 0) endIndex = Math.min(endIndex, questionIndex);
        return afterScheme.substring(0, endIndex);
    }

    /**
     * 从 peer 提取数据库实例名（库名）。
     */
    private static String extractDbInstance(String peer) {
        if (peer == null) return null;
        String lower = peer.toLowerCase();
        if (lower.startsWith("mysql:") || lower.startsWith("postgresql:") || lower.startsWith("sqlserver:")) {
            int slash = peer.lastIndexOf('/');
            if (slash >= 0 && slash < peer.length() - 1) {
                return peer.substring(slash + 1);
            }
        }
        if (lower.startsWith("oracle:")) {
            int slash = peer.lastIndexOf('/');
            if (slash >= 0 && slash < peer.length() - 1) {
                return peer.substring(slash + 1);
            }
        }
        if (lower.startsWith("h2:")) {
            String rest = peer.substring(3);
            int colon = rest.lastIndexOf(':');
            if (colon >= 0 && colon < rest.length() - 1) {
                return rest.substring(colon + 1);
            }
            return rest;
        }
        return null;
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
            System.out.println("[DEBUG-JDBC-Exec] getSql reflective error: " + e);
            return null;
        } catch (Throwable t) {
            System.out.println("[DEBUG-JDBC-Exec] getSql error: " + t);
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
