package com.apm.agent.plugin.redis.jedis;

/**
 * Redis 插件公共工具 —— 通过反射访问 shaded 的 TraceContext，避免 Advice 内联后
 * 直接引用 Agent 私有类导致 NoClassDefFoundError / IllegalAccessError。
 */
public final class RedisCommonUtil {

    private static final String TC_CLASS = "com.apm.shaded.common.context.TraceContext";

    private RedisCommonUtil() {
    }

    /**
     * 判断当前链路 Span 栈中是否已存在相同 operationName 的活跃 Span。
     * 用于防重入：Jedis 父子类（Connection/Client）同时织入 sendCommand 时，内层调用跳过，
     * 避免重复 Span。
     */
    public static boolean hasActiveRedisSpan(String operationName) {
        if (operationName == null) {
            return false;
        }
        try {
            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            return (Boolean) tcClass.getMethod("hasActiveSpanWithOpName", String.class)
                    .invoke(null, operationName);
        } catch (Throwable t) {
            return false;
        }
    }
}