package com.apm.agent.plugin.springmvc;

import com.apm.agent.context.Log4j2TraceCache;
import com.apm.agent.context.MdcUtil;
import com.apm.agent.util.AgentDebugLog;
import net.bytebuddy.asm.Advice;

/**
 * 容器级清理 Advice —— 织入 Tomcat StandardWrapperValve#invoke 的 onExit。
 * <p>
 * 该方法是 Servlet 请求的最外层调用：StandardWrapperValve 在 filterChain 返回后、
 * 于 catch 中打印容器层 ERROR 日志（"Servlet.service() threw exception"），随后方法返回。
 * 因此此处 onExit 晚于所有业务日志与 ERROR 日志，此时清理是安全的：
 * <ul>
 *   <li>清 {@link Log4j2TraceCache}：span 已停且请求已结束，避免 Tomcat 线程池复用后
 *       同线程的异步任务 / 下一请求误关联上一请求 traceId（串号）；</li>
 *   <li>清 MDC：与 DispatcherAdvice 写入对称，保证线程回到池中时不残留 traceId。</li>
 * </ul>
 * 注意：DispatcherAdvice.onExit（doDispatch 返回）必须<b>不</b>清理，否则容器层 ERROR 丢失 traceId。
 */
public class ContainerCleanupAdvice {

    private static final String MDC_KEY = "traceId";
    private static final String TC_CLASS = "com.apm.shaded.common.context.TraceContext";

    @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class)
    public static void onExit() {
        try {
            // 清理 TraceContext：防止 ThreadLocal 泄漏 traceId，避免 Tomcat 线程池复用后
            // 下一请求复用上一请求的 traceId（导致同一 traceId 下出现多棵独立 span 树）
            try {
                Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
                tcClass.getMethod("clear").invoke(null);
            } catch (Throwable t) {
                AgentDebugLog.log("[DEBUG-SpringMvc] TraceContext.clear failed: " + t);
            }

            Log4j2TraceCache.clear();
            MdcUtil.remove(MDC_KEY);
            AgentDebugLog.log("[DEBUG-SpringMvc] container cleanup done");
        } catch (Throwable t) {
            AgentDebugLog.log("[DEBUG-SpringMvc] container cleanup error: " + t);
        }
    }
}