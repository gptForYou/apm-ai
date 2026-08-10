package com.apm.agent.plugin.jdbc;

/**
 * 跨 ClassLoader 安全的数据库连接信息传递容器
 * <p>
 * 在 getConnection 时捕获数据库地址，在 execute 时使用。
 * 使用独立 public Class 持有 ThreadLocal，避免 ByteBuddy 内联 Advice 代码时
 * 因 access$ 合成方法在不同 ClassLoader 间不可见而触发 IllegalAccessError。
 */
public final class DatabasePeerHolder {

    private DatabasePeerHolder() {
    }

    public static final ThreadLocal<String> PEER = new ThreadLocal<>();

    public static String get() {
        return PEER.get();
    }

    public static void set(String peer) {
        PEER.set(peer);
    }

    public static void remove() {
        PEER.remove();
    }
}
