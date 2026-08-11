package com.apm.agent.context;

/**
 * MDC 读写工具 —— 独立公共类（apm-agent-core）。
 * <p>
 * 不能把这些逻辑写成 Advice 类的私有方法：ByteBuddy 内联 Advice 到应用类后，
 * 内联代码引用 Advice 类的私有成员会因类加载器/访问权限差异抛 IllegalAccessError
 * （已被实测证实）。放在本类的公有静态方法中，内联代码可安全调用。
 * 内部用应用 TCCL 反射 slf4j MDC / log4j2 ThreadContext，避免类型加载冲突。
 */
public final class MdcUtil {

    private MdcUtil() {
    }

    /** 写入 MDC：优先 slf4j，其次 log4j2 ThreadContext（应用 TCCL 反射）。 */
    public static void put(String key, String value) {
        String result = "both-fail";
        try {
            Class<?> mdc = Class.forName("org.slf4j.MDC", false, Thread.currentThread().getContextClassLoader());
            mdc.getMethod("put", String.class, String.class).invoke(null, key, value);
            result = "slf4j-ok";
        } catch (Throwable ignored) {
        }
        try {
            Class<?> ctx = Class.forName("org.apache.logging.log4j.ThreadContext", false,
                    Thread.currentThread().getContextClassLoader());
            ctx.getMethod("put", String.class, String.class).invoke(null, key, value);
            result = result + " log4j-ok";
        } catch (Throwable ignored) {
            result = result + " log4j-fail";
        }
        com.apm.agent.util.AgentDebugLog.log("[DEBUG-SpringMvc] mdcPut " + key + "=" + value + " -> " + result);
    }

    /** 移除 MDC 键，与 {@link #put} 对称。 */
    public static void remove(String key) {
        try {
            Class<?> mdc = Class.forName("org.slf4j.MDC", false, Thread.currentThread().getContextClassLoader());
            mdc.getMethod("remove", String.class).invoke(null, key);
            return;
        } catch (Throwable ignored) {
        }
        try {
            Class<?> ctx = Class.forName("org.apache.logging.log4j.ThreadContext", false,
                    Thread.currentThread().getContextClassLoader());
            ctx.getMethod("remove", String.class).invoke(null, key);
        } catch (Throwable ignored) {
        }
    }
}