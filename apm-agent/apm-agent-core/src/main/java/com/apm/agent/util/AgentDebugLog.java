package com.apm.agent.util;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.time.LocalDateTime;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.List;
import java.util.Map;

/**
 * 异步调试日志 —— 只在 agent 侧使用，避免把同步文件 I/O 放到类加载 / 请求热路径上。
 * 通过后台守护线程批量写盘，队列满时直接丢弃（非阻塞），不会拖慢业务线程。
 * <p>
 * 支持多个日志文件（如 apm 主日志、beetlsql 日志）。路径通过系统属性指定
 * （{@code apm.debug.log} / {@code beetlsql.debug.log}）或手动 {@link #init} 追加。
 */
public final class AgentDebugLog {

    private static final int CAPACITY = 20000;
    private static final BlockingQueue<String> QUEUE = new ArrayBlockingQueue<>(CAPACITY);
    private static final AtomicBoolean STARTED = new AtomicBoolean(false);
    /** 通过系统属性注册的目标文件（首个 init 读取后固化） */
    private static final List<PrintWriter> WRITERS = new CopyOnWriteArrayList<>();
    /** 噪音日志限流：前缀 -> 上次写入时间戳（毫秒） */
    private static final Map<String, Long> NOISY_LAST = new ConcurrentHashMap<>();
    private static final long NOISY_WINDOW_MS = 1000L;

    private AgentDebugLog() {
    }

    /**
     * 启动后台写线程并注册（追加）日志输出目标。多次调用可追加多个文件。
     */
    public static synchronized void init(String path) {
        if (path == null || path.trim().isEmpty()) {
            return;
        }
        try {
            File f = new File(path.trim());
            File parent = f.getAbsoluteFile().getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            PrintWriter writer = new PrintWriter(new BufferedWriter(new FileWriter(f, true)));
            WRITERS.add(writer);
        } catch (Exception ignored) {
            // 无法打开日志文件时静默降级，绝不抛出
        }
        if (STARTED.compareAndSet(false, true)) {
            Thread t = new Thread(AgentDebugLog::run, "apm-agent-debug-log");
            t.setDaemon(true);
            t.start();
        }
    }

    private static void run() {
        try {
            while (true) {
                try {
                    String line = QUEUE.poll(500, TimeUnit.MILLISECONDS);
                    if (line == null) {
                        flush();
                        continue;
                    }
                    for (PrintWriter w : WRITERS) {
                        w.println(line);
                    }
                    if (QUEUE.isEmpty()) {
                        flush();
                    }
                } catch (InterruptedException e) {
                    break;
                }
            }
        } finally {
            flush();
            for (PrintWriter w : WRITERS) {
                w.close();
            }
        }
    }

    private static void flush() {
        for (PrintWriter w : WRITERS) {
            w.flush();
        }
    }

    /**
     * 追加一行日志。非阻塞：队列满时直接丢弃。
     */
    public static void log(String msg) {
        if (!STARTED.get() || WRITERS.isEmpty()) {
            return;
        }
        // 队列满时 offer 返回 false，直接丢弃，绝不让调用线程等待
        QUEUE.offer(LocalDateTime.now() + " " + msg);
    }

    /**
     * 追加一行高频噪音日志（非阻塞），并按前缀限流：同一前缀 1 秒内最多写 1 条。
     * 用于类加载期 Discovery/Complete/Transformed 等海量诊断，避免淹没 captured 等关键日志。
     */
    public static void logNoisy(String msg) {
        if (!STARTED.get() || WRITERS.isEmpty()) {
            return;
        }
        String key = noisyKey(msg);
        long now = System.currentTimeMillis();
        Long last = NOISY_LAST.get(key);
        if (last != null && now - last < NOISY_WINDOW_MS) {
            return; // 限流丢弃
        }
        NOISY_LAST.put(key, now);
        QUEUE.offer(LocalDateTime.now() + " " + msg);
    }

    /** 取消息前 N 个字符作为限流 key（识别日志类别，忽略其后动态内容）。 */
    private static String noisyKey(String msg) {
        int n = Math.min(48, msg.length());
        return msg.substring(0, n);
    }
}