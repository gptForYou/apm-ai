package com.apm.agent.plugin.jdbc;

import net.bytebuddy.asm.Advice;

/**
 * ByteBuddy Advice —— 拦截 PreparedStatement.setXxx(int, value) 捕获绑定参数
 * <p>
 * 通过反射调用 JdbcParamHolder.set() —— 绕过跨 ClassLoader 引用限制。
 * Advice 代码只引用 JDK 核心类。
 */
public class SetParamAdvice {

    private static final int MAX_PARAM_LENGTH = 500;

    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static void onEnter(
            @Advice.This Object statement,
            @Advice.Argument(0) int index,
            @Advice.Argument(1) Object value) {
        try {
            Class<?> holder = Class.forName(
                    "com.apm.agent.plugin.jdbc.JdbcParamHolder",
                    true, ClassLoader.getSystemClassLoader());
            holder.getMethod("set", Object.class, int.class, Object.class)
                    .invoke(null, statement, index, normalize(value));
        } catch (ReflectiveOperationException e) {
            // ignore
        }
    }

    /**
     * 规范化参数值：String 加单引号、单引号转义，其他类型直接 toString，超长截断。
     */
    public static Object normalize(Object value) {
        if (value == null) return "NULL";
        String s = value.toString();
        if (s.length() > MAX_PARAM_LENGTH) {
            s = s.substring(0, MAX_PARAM_LENGTH) + "...";
        }
        if (value instanceof String || value instanceof java.util.Date) {
            return "'" + s.replace("'", "''") + "'";
        }
        return s;
    }
}
