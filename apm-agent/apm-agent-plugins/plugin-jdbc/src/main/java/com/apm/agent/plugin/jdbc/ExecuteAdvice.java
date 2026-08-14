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
            @Advice.This Object statement) {

        if (!methodName.startsWith("execute")) {
            return null;
        }

        try {
            String sql = getSql();
            String sqlWithParams = getSqlWithParams(statement, sql);
            String peer = getPeer(statement);
            String opType = extractOp(sql);
            String dbType = capFirst(extractDbType(statement, peer));
            String operationName = dbType + "/" + opType + "/JDBC";

            // 防重入：当前活跃 span 若已是同一 SQL 的 DB span，则跳过（避免父类+子类/包装类重复织入导致重复 Span）
            boolean dup = isDuplicateDbSpan(operationName, sql);
            if (dup) {
                return null;
            }

            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            Object span = tcClass.getMethod(TC_CREATE_EXIT, String.class, String.class, String.class)
                    .invoke(null, operationName, "DATABASE", peer);

            if (span != null) {
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "db.statement", sql != null ? sql : "");
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "db.statement.sql", sqlWithParams != null ? sqlWithParams : "");
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "db.type", extractDbType(statement, peer));
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "jdbc.method", methodName);
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "db.peer", peer);
                String instance = extractDbInstance(statement, peer);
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

    public static String extractOp(String sql) {
        if (sql == null) return "EXECUTE";
        String u = sql.toUpperCase().trim();
        if (u.startsWith("SELECT")) return "SELECT";
        if (u.startsWith("INSERT")) return "INSERT";
        if (u.startsWith("UPDATE")) return "UPDATE";
        if (u.startsWith("DELETE")) return "DELETE";
        return "EXECUTE";
    }

    public static String capFirst(String s) {
        if (s == null || s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /**
     * 判断当前链路中是否已存在相同的 DB Span。
     * 多个 JDBC 插件/继承链类同时织入同一 execute 方法时，可能创建重复 Span。
     * 若 Span 栈中已有相同 operationName 的活跃 DB Span（含同 SQL），视为重复并跳过。
     */
    public static boolean isDuplicateDbSpan(String operationName, String sql) {
        try {
            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            boolean hasOp = (Boolean) tcClass.getMethod("hasActiveSpanWithOpName", String.class)
                    .invoke(null, operationName);
            if (!hasOp) {
                return false;
            }
            Object active = tcClass.getMethod("activeSpan").invoke(null);
            if (active == null) {
                return false;
            }
            java.util.Map<?, ?> tags = (java.util.Map<?, ?>) active.getClass().getMethod("getTags").invoke(active);
            Object existingSql = tags.get("db.statement");
            if (existingSql == null || sql == null) {
                return true;
            }
            return existingSql.equals(sql);
        } catch (ReflectiveOperationException e) {
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 获取数据库 peer 地址
     * <p>
     * 优先从 DatabasePeerHolder（连接建立时捕获）读取；若为空（例如连接池线程与
     * 执行线程不同，ThreadLocal 未传播），则回退到从 Statement 关联的 Connection
     * 元数据中提取。
     */
    public static String getPeer(Object statement) {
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
    public static String extractPeerFromUrl(String url) {
        if (url == null) return null;
        String lower = url.toLowerCase();
        if (lower.startsWith("jdbc:mysql:") || lower.startsWith("jdbc:mariadb:")) {
            return extractHostPort(url);
        }
        if (lower.startsWith("jdbc:h2:")) {
            String rest = url.substring("jdbc:h2:".length());
            // 去掉连接参数（; 或 ? 之后），如 jdbc:h2:mem:apm_demo;DB_CLOSE_DELAY=-1 → h2:mem:apm_demo
            int semi = rest.indexOf(';');
            int question = rest.indexOf('?');
            if (semi >= 0) rest = rest.substring(0, semi);
            else if (question >= 0) rest = rest.substring(0, question);
            return "h2:" + rest;
        }
        if (lower.startsWith("jdbc:postgresql:") || lower.startsWith("jdbc:sqlserver:")) {
            return extractHostPort(url);
        }
        if (lower.startsWith("jdbc:sqlite:")) {
            return "sqlite:" + url.substring("jdbc:sqlite:".length());
        }
        return url;
    }

    public static String extractHostPort(String url) {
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
    public static String extractDbInstance(String peer) {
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
            // peer 已去掉连接参数；取冒号后（mem:apm_demo → apm_demo）或整个 rest
            int colon = rest.lastIndexOf(':');
            if (colon >= 0 && colon < rest.length() - 1) {
                return rest.substring(colon + 1);
            }
            if (colon >= 0) return rest.substring(colon + 1);
            return rest;
        }
        return null;
    }

    /**
     * 从 peer 地址推断数据库类型
     */
    public static String extractDbType(String peer) {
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

    /**
     * 获取 Statement 关联的 Connection 的 JDBC URL（无法获取时返回 null）。
     */
    public static String getConnectionUrl(Object statement) {
        if (statement instanceof java.sql.Statement) {
            try {
                java.sql.Connection conn = ((java.sql.Statement) statement).getConnection();
                if (conn != null) {
                    String url = conn.getMetaData().getURL();
                    if (url != null && !url.isEmpty()) {
                        return url;
                    }
                }
            } catch (Throwable t) {
                // ignore
            }
        }
        return null;
    }

    /**
     * 推断数据库类型：优先用 peer，若 peer 无法识别则回退到 Statement 关联的 Connection URL。
     */
    public static String extractDbType(Object statement, String peer) {
        String type = extractDbType(peer);
        if (!"jdbc".equals(type)) {
            return type;
        }
        String url = getConnectionUrl(statement);
        if (url != null) {
            String t = extractDbType(url);
            if (!"jdbc".equals(t)) {
                return t;
            }
        }
        return type;
    }

    /**
     * 从 JDBC URL 提取数据库实例名（库名），如 jdbc:mysql://host:3306/scf6_demo → scf6_demo。
     */
    public static String extractDbInstanceFromUrl(String url) {
        if (url == null) return null;
        int schemeEnd = url.indexOf("://");
        if (schemeEnd < 0) return null;
        int slash = url.indexOf('/', schemeEnd + 3);
        if (slash < 0 || slash >= url.length() - 1) return null;
        int q = url.indexOf('?', slash);
        int semi = url.indexOf(';', slash);
        int end = url.length();
        if (q > slash) end = Math.min(end, q);
        if (semi > slash) end = Math.min(end, semi);
        String db = url.substring(slash + 1, end);
        return db.isEmpty() ? null : db;
    }

    /**
     * 提取数据库实例名：优先用 peer，peer 无法提取时回退到 Statement 关联的 Connection URL。
     */
    public static String extractDbInstance(Object statement, String peer) {
        String instance = extractDbInstance(peer);
        if (instance != null) {
            return instance;
        }
        return extractDbInstanceFromUrl(getConnectionUrl(statement));
    }

    @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class)
    public static void onExit(
            @Advice.Enter Object span,
            @Advice.Thrown Throwable thrown,
            @Advice.This Object statement) {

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
            removeParams(statement);
        } catch (ReflectiveOperationException e) {
            // swallow
        }
    }

    public static String getSql() {
        try {
            Class<?> holder = Class.forName(
                    "com.apm.agent.plugin.jdbc.JdbcSqlHolder",
                    true, ClassLoader.getSystemClassLoader());
            return (String) holder.getMethod("get").invoke(null);
        } catch (ReflectiveOperationException e) {
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 将 PreparedStatement 绑定参数替换到 SQL 中的 ? 占位符，返回可读的完整 SQL。
     */
    public static String getSqlWithParams(Object statement, String sql) {
        if (sql == null || !sql.contains("?")) {
            return sql;
        }
        try {
            Class<?> holder = Class.forName(
                    "com.apm.agent.plugin.jdbc.JdbcParamHolder",
                    true, ClassLoader.getSystemClassLoader());
            @SuppressWarnings("unchecked")
            java.util.Map<Integer, Object> params = (java.util.Map<Integer, Object>)
                    holder.getMethod("get", Object.class).invoke(null, statement);
            if (params == null || params.isEmpty()) {
                return sql;
            }
            StringBuilder sb = new StringBuilder(sql.length() + 32);
            int paramIndex = 1;
            for (int i = 0; i < sql.length(); i++) {
                char c = sql.charAt(i);
                if (c == '?') {
                    Object value = params.get(paramIndex++);
                    sb.append(value != null ? value : "?");
                } else {
                    sb.append(c);
                }
            }
            return sb.toString();
        } catch (ReflectiveOperationException e) {
            return sql;
        } catch (Throwable t) {
            return sql;
        }
    }

    public static void removeParams(Object statement) {
        try {
            Class<?> holder = Class.forName(
                    "com.apm.agent.plugin.jdbc.JdbcParamHolder",
                    true, ClassLoader.getSystemClassLoader());
            holder.getMethod("remove", Object.class).invoke(null, statement);
        } catch (ReflectiveOperationException e) {
            // swallow
        }
    }

    public static void removeSql() {
        try {
            Class<?> holder = Class.forName(
                    "com.apm.agent.plugin.jdbc.JdbcSqlHolder",
                    true, ClassLoader.getSystemClassLoader());
            holder.getMethod("remove").invoke(null);
        } catch (ReflectiveOperationException e) {
            // swallow
        }
    }

    public static void removePeer() {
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
