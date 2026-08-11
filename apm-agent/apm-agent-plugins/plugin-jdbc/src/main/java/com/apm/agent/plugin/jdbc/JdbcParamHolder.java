package com.apm.agent.plugin.jdbc;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 跨 ClassLoader 安全的 SQL 绑定参数容器
 * <p>
 * 按 PreparedStatement 实例（identity）保存 setXxx 设置的参数，
 * 供 execute 时拼入 SQL。使用 WeakHashMap 避免 Statement 泄漏。
 * 类和方法均为 public，ByteBuddy 编织的 Advice 代码可直接调用，无需反射。
 */
public final class JdbcParamHolder {

    private JdbcParamHolder() {
    }

    private static final ThreadLocal<WeakHashMap<Object, Map<Integer, Object>>> PARAMS = new ThreadLocal<>();

    private static Map<Integer, Object> paramsFor(Object stmt) {
        WeakHashMap<Object, Map<Integer, Object>> map = PARAMS.get();
        if (map == null) {
            map = new WeakHashMap<>();
            PARAMS.set(map);
        }
        Map<Integer, Object> params = map.get(stmt);
        if (params == null) {
            params = new HashMap<>();
            map.put(stmt, params);
        }
        return params;
    }

    public static void set(Object stmt, int index, Object value) {
        if (stmt == null) return;
        paramsFor(stmt).put(index, value);
    }

    /**
     * 返回按参数位置 1..n 排序的参数值列表（无参数返回空列表）
     */
    public static Map<Integer, Object> get(Object stmt) {
        if (stmt == null) return Collections.emptyMap();
        WeakHashMap<Object, Map<Integer, Object>> map = PARAMS.get();
        if (map == null) return Collections.emptyMap();
        Map<Integer, Object> params = map.get(stmt);
        if (params == null) return Collections.emptyMap();
        return new HashMap<>(params);
    }

    public static void remove(Object stmt) {
        if (stmt == null) return;
        WeakHashMap<Object, Map<Integer, Object>> map = PARAMS.get();
        if (map == null) return;
        map.remove(stmt);
    }

    public static void clear() {
        PARAMS.remove();
    }
}
