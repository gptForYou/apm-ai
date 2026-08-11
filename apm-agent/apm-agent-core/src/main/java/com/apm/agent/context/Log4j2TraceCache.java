package com.apm.agent.context;

/**
 * 每线程最近一次观测到的 agent traceId 缓存。
 * <p>
 * 独立于任何 Advice 类（位于 apm-agent-core 公共模块，plugin-log4j2 与
 * plugin-springmvc 均可使用）。ByteBuddy 会把 Advice 方法内联进应用类
 * （如 LoggerConfig），内联代码若直接引用 Advice 类的静态字段会因类加载器/
 * 访问权限差异抛 IllegalAccessError；本类只暴露公有静态方法，内联代码安全调用。
 * <p>
 * 生命周期约束（防线程池复用串号）：
 * <ul>
 *   <li>span 活跃时 {@link #set(String)} 记录当前请求 traceId；</li>
 *   <li>span 停止后、请求仍未结束（容器层 ERROR 日志等）可读取兜底 traceId；</li>
 *   <li>请求完全结束时（springmvc 插件织入 StandardWrapperValve.invoke 的 onExit）
 *       调用 {@link #clear()}，避免 Tomcat 线程池复用后误关联上一请求。</li>
 * </ul>
 */
public final class Log4j2TraceCache {

    private static final ThreadLocal<String> LAST_TRACE_ID = new ThreadLocal<>();

    private Log4j2TraceCache() {
    }

    /** 记录本线程最近一次 agent traceId（span 活跃时）。 */
    public static void set(String traceId) {
        LAST_TRACE_ID.set(traceId);
    }

    /** 读取本线程最近一次 agent traceId，无则 null。 */
    public static String get() {
        return LAST_TRACE_ID.get();
    }

    /** 请求结束时清理，避免 Tomcat 线程池复用导致串号。 */
    public static void clear() {
        LAST_TRACE_ID.remove();
    }
}