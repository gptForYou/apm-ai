package com.apm.agent.plugin.redis.jedis;

import java.util.ArrayDeque;

/**
 * Redis 命令 Span 待结束队列 —— ThreadLocal 持有，命令发送创建 Span 后入队，
 * 响应读取时出队并结束 Span。
 * <p>
 * 使用独立 public Class + ThreadLocal，避免 ByteBuddy 内联 Advice 代码访问私有成员
 * 在不同 ClassLoader 间触发 IllegalAccessError（与 JDBC 插件 Holder 约定一致）。
 * 单一命令串行执行时保证 FIFO：create(sendCommand) → stop(getOne/getAll) 一一对应。
 * 管道/事务批量执行时理论上可能乱序，属可接受的边界情况。
 */
public final class RedisCommandHolder {

    private RedisCommandHolder() {
    }

    private static final ThreadLocal<ArrayDeque<Object>> PENDING = new ThreadLocal<>();

    /**
     * 记录一个已创建、尚未结束的 Span。
     */
    public static void pushSpan(Object span) {
        if (span == null) {
            return;
        }
        ArrayDeque<Object> queue = PENDING.get();
        if (queue == null) {
            queue = new ArrayDeque<>();
            PENDING.set(queue);
        }
        queue.addLast(span);
    }

    /**
     * 取出最早一个待结束的 Span（无则返回 null）。
     */
    public static Object pollSpan() {
        ArrayDeque<Object> queue = PENDING.get();
        if (queue == null) {
            return null;
        }
        if (queue.isEmpty()) {
            PENDING.remove();
            return null;
        }
        return queue.pollFirst();
    }

    public static void clear() {
        PENDING.remove();
    }
}