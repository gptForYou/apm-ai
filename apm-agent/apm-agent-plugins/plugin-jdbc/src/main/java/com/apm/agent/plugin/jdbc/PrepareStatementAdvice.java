package com.apm.agent.plugin.jdbc;

import net.bytebuddy.asm.Advice;

/**
 * ByteBuddy Advice —— 拦截 Connection.prepareStatement(String sql) 捕获 SQL 文本
 * <p>
 * 通过反射调用 JdbcSqlHolder.set() —— 绕过跨 ClassLoader 引用限制。
 * Advice 代码只引用 JDK 核心类（Class, String, ReflectiveOperationException）。
 */
public class PrepareStatementAdvice {

    private static final int MAX_SQL_LENGTH = 2000;

    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static void onEnter(
            @Advice.Origin("#m") String methodName,
            @Advice.Origin("#t") String className,
            @Advice.Argument(0) String sql) {
        if (sql == null) return;
        System.out.println("[DEBUG-JDBC-Prep] onEnter className=" + className + " method=" + methodName + " sql=" + sql);
        try {
            Class<?> holder = Class.forName(
                    "com.apm.agent.plugin.jdbc.JdbcSqlHolder",
                    true, ClassLoader.getSystemClassLoader());
            holder.getMethod("set", String.class).invoke(null, truncate(sql));
        } catch (ReflectiveOperationException e) {
            System.err.println("[DEBUG-JDBC-Prep] ERROR: " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void onExit() {
        // SQL 已存入 JdbcSqlHolder，等待 PreparedStatement.execute 时使用
    }

    private static String truncate(String sql) {
        if (sql == null) return "";
        return sql.length() > MAX_SQL_LENGTH ? sql.substring(0, MAX_SQL_LENGTH) + "..." : sql;
    }
}
