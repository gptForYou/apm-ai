package com.apm.agent.plugin.redis.jedis;

import net.bytebuddy.asm.Advice;

/**
 * ByteBuddy Advice —— 拦截 Jedis {@code Connection.readProtocolWithCheckingBroken()} 结束 CACHE Span。
 * <p>
 * Jedis 3.x 的 Connection 中所有命令响应读取（getStatusCodeReply/getBinaryBulkReply/
 * getIntegerReply/getOne/getAll 等）最终统一经过 readProtocolWithCheckingBroken()，
 * 此时命令已完成完整网络往返，结束由 {@code RedisCommandAdvice} 创建并压栈的对应 Span。
 * <p>
 * 与 JDBC 插件一致，所有共享类（{@code RedisCommandHolder}、TraceContext 等）通过
 * {@code Class.forName} + 反射访问，避免 Advice 内联到应用类后直接引用 Agent 私有类
 * 而触发 NoClassDefFoundError / IllegalAccessError。
 * <p>
 * 异常（如 JedisConnectionException）在响应读取方法中抛出，通过 onExit 的
 * {@code @Advice.Thrown} 捕获并标记到 Span 上。
 */
public class RedisReplyAdvice {

    private static final String TC_CLASS = "com.apm.shaded.common.context.TraceContext";
    private static final String TC_STOP = "stopSpan";
    private static final String TC_TAG = "tag";
    private static final String TC_ERROR = "errorOccurred";
    private static final String HOLDER_CLASS = "com.apm.agent.plugin.redis.jedis.RedisCommandHolder";

    private static final int MAX_REPLY_LENGTH = 200;

    @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class)
    public static void onExit(@Advice.Return(readOnly = true) Object reply,
                              @Advice.Thrown Throwable thrown) {
        Object span = null;
        try {
            span = Class.forName(HOLDER_CLASS, false, ClassLoader.getSystemClassLoader())
                    .getMethod("pollSpan").invoke(null);
        } catch (Throwable t) {
            return;
        }
        if (span == null) {
            return;
        }
        try {
            if (thrown != null) {
                span.getClass().getMethod(TC_ERROR, Throwable.class).invoke(span, thrown);
                span.getClass().getMethod(TC_TAG, String.class, String.class)
                        .invoke(span, "error.kind", thrown.getClass().getSimpleName());
            } else {
                String replyStr = formatReply(reply);
                if (replyStr != null) {
                    span.getClass().getMethod(TC_TAG, String.class, String.class)
                            .invoke(span, "redis.reply", replyStr);
                }
            }
            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            tcClass.getMethod(TC_STOP).invoke(null);
        } catch (Throwable t) {
            // 静默失败
        }
    }

    /**
     * 将命令返回值序列化为可读字符串。
     * <p>
     * Jedis 响应可能是 byte[]（Bulk/Status）、Long（Integer）、List（Multi-Bulk）等，
     * 统一转换为 UTF-8 文本并限制长度，避免超大响应撑爆 Span Tag。
     */
    public static String formatReply(Object reply) {
        if (reply == null) {
            return null;
        }
        try {
            if (reply instanceof byte[]) {
                return truncate(new String((byte[]) reply, java.nio.charset.StandardCharsets.UTF_8));
            }
            if (reply instanceof java.util.List) {
                StringBuilder sb = new StringBuilder();
                for (Object item : (java.util.List<?>) reply) {
                    if (sb.length() > 0) {
                        sb.append(", ");
                    }
                    if (item instanceof byte[]) {
                        sb.append(new String((byte[]) item, java.nio.charset.StandardCharsets.UTF_8));
                    } else {
                        sb.append(item);
                    }
                    if (sb.length() > MAX_REPLY_LENGTH) {
                        break;
                    }
                }
                return truncate(sb.toString());
            }
            return truncate(String.valueOf(reply));
        } catch (Throwable t) {
            return null;
        }
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() > MAX_REPLY_LENGTH ? s.substring(0, MAX_REPLY_LENGTH) + "..." : s;
    }
}