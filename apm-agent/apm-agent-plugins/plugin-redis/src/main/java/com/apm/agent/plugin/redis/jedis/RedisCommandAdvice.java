package com.apm.agent.plugin.redis.jedis;

import net.bytebuddy.asm.Advice;

/**
 * ByteBuddy Advice —— 拦截 Jedis {@code Connection.sendCommand(ProtocolCommand, byte[]...)} 创建 CACHE Span。
 * <p>
 * 与 JDBC 插件一致，所有共享类（{@link RedisCommandHolder}/{@link RedisCommonUtil}、
 * TraceContext 等）通过 {@code Class.forName} + 反射访问，避免 Advice 内联到
 * 应用类后直接引用 Agent 私有类而触发 NoClassDefFoundError / IllegalAccessError。
 * <p>
 * 命令名通过反射调用 {@code cmd.getRaw()} 获取（Jedis 2.x 的 Protocol.Command 枚举与
 * 3.x 的 ProtocolCommand 接口均实现 getRaw()，返回命令字节），命令首参数为 key。
 * peer 通过反射读取 Connection 的 host / port。
 * <p>
 * Span 在命令发送时创建并压入 {@code RedisCommandHolder}，待响应读取
 * （{@code readProtocolWithCheckingBroken()}）时由 {@code RedisReplyAdvice} 结束，
 * 覆盖完整网络往返耗时。
 */
public class RedisCommandAdvice {

    private static final String LAYER_CACHE = "CACHE";

    private static final String TC_CLASS = "com.apm.shaded.common.context.TraceContext";
    private static final String TC_CREATE_EXIT = "createExitSpan";
    private static final String TC_TAG = "tag";
    private static final String HOLDER_CLASS = "com.apm.agent.plugin.redis.jedis.RedisCommandHolder";
    private static final String COMMON_CLASS = "com.apm.agent.plugin.redis.jedis.RedisCommonUtil";

    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static void onEnter(
            @Advice.Argument(0) Object cmd,
            @Advice.Argument(1) Object args,
            @Advice.This Object connection) {

        if (cmd == null || connection == null) {
            return;
        }

        try {
            String commandName = extractCommand(cmd);
            if (commandName == null || commandName.isEmpty()) {
                return;
            }
            String key = extractKey(args);
            String peer = extractPeer(connection);

            String operationName = "Redis:" + commandName;

            boolean dup = (Boolean) Class.forName(COMMON_CLASS, false, ClassLoader.getSystemClassLoader())
                    .getMethod("hasActiveRedisSpan", String.class).invoke(null, operationName);
            if (dup) {
                return;
            }

            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            Object span = tcClass.getMethod(TC_CREATE_EXIT, String.class, String.class, String.class)
                    .invoke(null, operationName, LAYER_CACHE, peer);
            if (span == null) {
                return;
            }
            span.getClass().getMethod(TC_TAG, String.class, String.class)
                    .invoke(span, "db.type", "redis");
            span.getClass().getMethod(TC_TAG, String.class, String.class)
                    .invoke(span, "db.peer", peer != null ? peer : "");
            span.getClass().getMethod(TC_TAG, String.class, String.class)
                    .invoke(span, "redis.command", commandName);
            if (key != null) {
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "redis.key", key);
            }
            Class.forName(HOLDER_CLASS, false, ClassLoader.getSystemClassLoader())
                    .getMethod("pushSpan", Object.class).invoke(null, span);
        } catch (Throwable t) {
            // 静默失败，不影响业务
        }
    }

    public static String extractCommand(Object cmd) {
        try {
            Object raw = cmd.getClass().getMethod("getRaw").invoke(cmd);
            if (raw instanceof byte[]) {
                return new String((byte[]) raw, java.nio.charset.StandardCharsets.UTF_8);
            }
            return raw != null ? raw.toString() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    public static String extractKey(Object args) {
        try {
            if (args instanceof byte[][]) {
                byte[][] arr = (byte[][]) args;
                if (arr.length > 0 && arr[0] != null) {
                    return new String(arr[0], java.nio.charset.StandardCharsets.UTF_8);
                }
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    public static String extractPeer(Object connection) {
        try {
            String host = (String) connection.getClass().getMethod("getHost").invoke(connection);
            Object port = connection.getClass().getMethod("getPort").invoke(connection);
            if (host != null && port != null) {
                return host + ":" + port;
            }
        } catch (Throwable t) {
            return null;
        }
        return null;
    }
}