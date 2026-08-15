package com.apm.agent.plugin.httpclient;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * HTTP 客户端插件持有者 —— 缓存 ServiceName + 连接级 Exit Span（防重入）。
 * <p>
 * 由 {@link HttpClientPlugin#defineTransform} 在插件加载时写入 ServiceName；
 * Advice（可能被内联进 Bootstrap 加载类）通过反射访问本类，避免内联代码直接引用 agent 类。
 */
public final class HttpTraceHolder {

    private static volatile String serviceName = "unknown-service";

    /** connection -> ExitSpan，防止同一连接的多个拦截方法（getResponseCode/getInputStream...）重复建 Span */
    private static final Map<Object, Object> ACTIVE_SPANS =
            Collections.synchronizedMap(new WeakHashMap<>());

    /** connection -> Boolean，防止 setRequestMethod 注入逻辑递归重入 */
    private static final Map<Object, Object> INJECTED =
            Collections.synchronizedMap(new WeakHashMap<>());

    private HttpTraceHolder() {
    }

    public static void setServiceName(String name) {
        if (name != null && !name.isEmpty()) {
            serviceName = name;
        }
    }

    public static String getServiceName() {
        return serviceName;
    }

    public static Map<Object, Object> getActiveSpans() {
        return ACTIVE_SPANS;
    }

    public static Map<Object, Object> getInjected() {
        return INJECTED;
    }
}