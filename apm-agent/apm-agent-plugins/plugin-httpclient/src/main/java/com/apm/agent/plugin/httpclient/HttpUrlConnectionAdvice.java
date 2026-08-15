package com.apm.agent.plugin.httpclient;

import net.bytebuddy.asm.Advice;

/**
 * JDK HttpURLConnection Advice —— 拦截子类声明的 {@code getInputStream()}。
 * <p>
 * JDK 请求流程（RestTemplate/SimpleBufferingClientHttpRequest）：
 * setRequestMethod（{@link HttpUrlConnectionInjectAdvice} 建 Exit Span + 注入请求头）→
 * 业务头 → connect()（也许是显式调用，也许是 getResponseCode 内部）→ getInputStream
 * （发请求 + 读响应 + 读 body，成功与失败两条路径都会经过）。
 * <p>
 * 成功：连接已建立、响应已解析。JDK8 中 status line 的解析在父类 getResponseCode() 内【在
 * getInputStream() 返回之后】才把 {@code responseCode} 字段从 -1 更新为真实值，因此不能直接
 * 读字段（此时仍为 -1），而是 onExit 里反射调用 getResponseCode() 强制解析出状态码。
 * 【重入防护】调用 getResponseCode() 会再次进入被拦截的 getInputStream()（advised），
 * 因此 onExit 一开始就先把 activeSpans 标记为 Boolean.TRUE，递归进入的 getInputStream
 * onEnter/onExit 会因 Boolean 直接跳过，避免递归和重复 stopSpan 误弹上层 Span。
 * <p>
 * 失败（如 ConnectException：Connection refused 在更早的 {@code connect()} 抛出）：
 * 由 {@link HttpUrlConnectionConnectAdvice}（connect）负责收尾；若异常从 getInputStream
 * 自身冒出（如 IO 错误发生在读响应阶段），本 Advice 的 @Advice.Thrown 也能兜住。
 * <p>
 * 兜底创建：连接未经过 setRequestMethod（第三方直连，仅调 getInputStream）时在此补建 Exit Span。
 * <p>
 * 目标类由 Bootstrap ClassLoader 加载：Advice 内联代码【禁止】直接引用任何 agent 类
 * （含本 Advice 的静态方法/字段、HttpTraceHolder/TraceContext 等），全部使用
 * Class.forName + 反射，辅助逻辑内联展开。
 */
public class HttpUrlConnectionAdvice {

    private static final String TC_CLASS = "com.apm.shaded.common.context.TraceContext";
    private static final String TC_CREATE_EXIT = "createExitSpan";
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
            if (v instanceof java.lang.Boolean) return null;
            if (v != null) return v;

            // 兜底：未经 setRequestMethod 的连接自行创建 Exit Span（尽力而为）
            try {
                Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
                Class<?> c = connection.getClass();
                java.net.URL url = (java.net.URL) c.getMethod("getURL").invoke(connection);
                String method;
                try {
                    method = (String) c.getMethod("getRequestMethod").invoke(connection);
                } catch (Throwable t) {
                    method = "GET";
                }
                int p = url.getPort();
                int port = p < 0 ? (url.getProtocol().equalsIgnoreCase("https") ? 443 : 80) : p;
                String path = url.getPath();
                if (path == null || path.isEmpty()) path = "/";
                String op = "HTTP " + (method != null ? method : "GET") + " " + path;
                Object span = tcClass.getMethod(TC_CREATE_EXIT, String.class, String.class, String.class)
                        .invoke(null, op, "HTTP", url.getHost() + ":" + port);
                if (span != null) {
                    span.getClass().getMethod(TC_TAG, String.class, String.class)
                            .invoke(span, "http.method", method != null ? method : "GET");
                    span.getClass().getMethod(TC_TAG, String.class, String.class)
                            .invoke(span, "http.url", url.toString());
                    active.put(connection, span);
                    return span;
                }
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            // swallow
        }
        return null;
    }

    @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class)
    public static void onExit(@Advice.This Object connection,
                              @Advice.Thrown Throwable thrown) {
        try {
            if (connection == null) return;
            Class<?> holder = Class.forName(HOLDER_CLASS, true, ClassLoader.getSystemClassLoader());
            java.util.Map<Object, Object> active =
                    (java.util.Map<Object, Object>) holder.getMethod(HOLDER_GET_ACTIVE).invoke(null);
            Object v = active.get(connection);
            if (v instanceof java.lang.Boolean) return;
            if (v == null) return;

            // 先标记 Boolean 防止重入：读取状态码时调 getResponseCode() 会再次进入本 Advice
            // （getResponseCode -> getInputStream），若不先标记会出现递归/二次 stopSpan 误弹上层。
            active.put(connection, java.lang.Boolean.TRUE);

            if (thrown != null) {
                v.getClass().getMethod(TAG_ERROR, Throwable.class).invoke(v, thrown);
                v.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(v, "error.kind", thrown.getClass().getSimpleName());
            } else {
                // 反射调用 getResponseCode()：JDK8 成功路径先执行 getInputStream（此处 Advice），
                // 随后才会在父类 getResponseCode() 内解析 status line 并把 responseCode 字段从 -1
                // 更新为真实值。若直接读字段此时仍为 -1，故主动调用一次强制解析（返回 code >= 100）。
                int code = -1;
                try {
                    java.lang.reflect.Method m = connection.getClass().getMethod("getResponseCode");
                    code = ((Integer) m.invoke(connection)).intValue();
                } catch (Throwable ignored) {
                }
                if (code >= 100) {
                    v.getClass().getMethod(TC_TAG, String.class, String.class)
                            .invoke(v, "http.status_code", String.valueOf(code));
                    if (code >= 500) {
                        v.getClass().getMethod(TC_TAG, String.class, String.class)
                                .invoke(v, "error", "true");
                    }
                }
            }
            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            tcClass.getMethod(TC_STOP).invoke(null);
        } catch (Throwable t) {
            // swallow
        }
    }
}