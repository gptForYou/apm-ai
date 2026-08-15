package com.apm.agent.plugin.httpclient;

import net.bytebuddy.asm.Advice;

/**
 * JDK HttpURLConnection 连接 Advice —— 拦截子类声明的 {@code connect()}。
 * <p>
 * RestTemplate(SimpleBufferingClientHttpRequest) 的执行顺序为：
 * setRequestMethod（{@link HttpUrlConnectionInjectAdvice} 建 Exit Span + 注入请求头）→
 * setRequestProperty(业务头) → connect()（【真正建立 TCP 连接】）→ getInputStream()（发请求+读响应）。
 * <p>
 * 关键：连接失败（如 ConnectException：Connection refused）在 connect() 内抛出，此时
 * getInputStream() 根本不会执行，因此成功路径的 {@link HttpUrlConnectionAdvice}
 * （getInputStream）无法收尾 Exit Span，导致 Exit Span 滞留线程栈、被 DispatcherAdvice.onExit
 * 误 stop（状态码记错、Entry Span 丢失）。
 * <p>
 * 本 Advice 专门处理连接错误：
 * <ul>
 *   <li>connect() 正常返回：什么都不做（响应尚未解析，状态码由 getInputStream 路径补齐）；</li>
 *   <li>connect() 抛出异常：补记 errorOccurred / error.kind，停止 Exit Span，并以
 *       {@link Boolean#TRUE} 覆盖 activeSpans 条目防止重复 stop。</li>
 * </ul>
 * <p>
 * 目标类由 Bootstrap ClassLoader 加载：Advice 内联代码【禁止】直接引用任何 agent 类
 * （含本 Advice 的静态方法/字段、HttpTraceHolder/TraceContext 等），全部使用
 * Class.forName + 反射，辅助逻辑内联展开。
 */
public class HttpUrlConnectionConnectAdvice {

    private static final String TC_CLASS = "com.apm.shaded.common.context.TraceContext";
    private static final String TC_STOP = "stopSpan";
    private static final String TC_TAG = "tag";
    private static final String TAG_ERROR = "errorOccurred";

    private static final String HOLDER_CLASS = "com.apm.agent.plugin.httpclient.HttpTraceHolder";
    private static final String HOLDER_GET_ACTIVE = "getActiveSpans";

    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static Object onEnter(@Advice.This Object connection) {
        try {
            if (connection == null) return null;
            Class<?> holder = Class.forName(HOLDER_CLASS, true, ClassLoader.getSystemClassLoader());
            java.util.Map<Object, Object> active =
                    (java.util.Map<Object, Object>) holder.getMethod(HOLDER_GET_ACTIVE).invoke(null);
            Object v = active.get(connection);
            if (v == null || v instanceof java.lang.Boolean) return null;
            return v;
        } catch (Throwable t) {
            return null;
        }
    }

    @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class)
    public static void onExit(@Advice.This Object connection,
                              @Advice.Enter Object span,
                              @Advice.Thrown Throwable thrown) {
        if (thrown == null) return;
        if (span == null) return;
        try {
            span.getClass().getMethod(TAG_ERROR, Throwable.class).invoke(span, thrown);
            span.getClass().getMethod(TC_TAG, String.class, String.class)
                    .invoke(span, "error.kind", thrown.getClass().getSimpleName());
            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            tcClass.getMethod(TC_STOP).invoke(null);
            Class<?> holder = Class.forName(HOLDER_CLASS, true, ClassLoader.getSystemClassLoader());
            ((java.util.Map<Object, Object>) holder.getMethod(HOLDER_GET_ACTIVE).invoke(null))
                    .put(connection, java.lang.Boolean.TRUE);
        } catch (Throwable t) {
            // swallow
        }
    }
}