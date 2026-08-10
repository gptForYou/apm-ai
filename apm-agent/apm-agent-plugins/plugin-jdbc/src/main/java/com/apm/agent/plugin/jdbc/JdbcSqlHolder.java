package com.apm.agent.plugin.jdbc;

/**
 * 跨 ClassLoader 安全的 SQL 传递容器
 * <p>
 * 使用独立 public Class 持有 ThreadLocal，避免 ByteBuddy 内联 Advice 代码时
 * 因 access$ 合成方法在不同 ClassLoader 间不可见而触发 IllegalAccessError。
 * <p>
 * 类和方法均为 public，ByteBuddy 编织的 Advice 代码可直接调用，无需反射。
 */
public final class JdbcSqlHolder {

    private JdbcSqlHolder() {
    }

    public static final ThreadLocal<String> SQL = new ThreadLocal<>();

    public static String get() {
        return SQL.get();
    }

    public static void set(String sql) {
        SQL.set(sql);
    }

    public static void remove() {
        SQL.remove();
    }
}
