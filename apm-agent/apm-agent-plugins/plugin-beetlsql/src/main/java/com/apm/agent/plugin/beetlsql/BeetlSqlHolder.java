package com.apm.agent.plugin.beetlsql;

/**
 * 通过 ThreadLocal 在 onEnter/onExit 之间传递 Span 操作名。
 * 避免使用 @Advice.Enter（跨 ClassLoader 时 ByteBuddy 传参会失败），
 * 参考：plugin-jdbc/JdbcSqlHolder.java
 */
public class BeetlSqlHolder {

    private static final ThreadLocal<String> SPAN_OP_NAME = new ThreadLocal<>();

    public static void setSpanOpName(String opName) {
        SPAN_OP_NAME.set(opName);
    }

    public static String getSpanOpName() {
        return SPAN_OP_NAME.get();
    }

    public static void clear() {
        SPAN_OP_NAME.remove();
    }
}
