package com.apm.agent.plugin.log4j2;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Log4j2 日志 SQL 持久化 —— 后台守护线程异步写盘。
 * <p>
 * 首次初始化时写入建表 SQL（CREATE TABLE IF NOT EXISTS），之后每条日志追加一条 INSERT。
 * 队列满时直接丢弃，不阻塞业务线程。路径通过系统属性 <b>apm.log4j.sql.path</b> 指定，
 * 缺省为当前目录 apm-logs.sql。
 */
public final class Log4j2SqlWriter {

    private static final int CAPACITY = 20000;
    private static final BlockingQueue<String> QUEUE = new ArrayBlockingQueue<>(CAPACITY);
    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);
    private static final AtomicBoolean WRITER_STARTED = new AtomicBoolean(false);

    private static volatile String sqlFilePath;

    private Log4j2SqlWriter() {
    }

    /**
     * 初始化：写入建表 SQL 并启动后台写线程。
     */
    public static synchronized void init() {
        String path = System.getProperty("apm.log4j.sql.path", "apm-logs.sql");
        if (path == null || path.trim().isEmpty()) {
            path = "apm-logs.sql";
        }
        sqlFilePath = path.trim();
        INITIALIZED.set(true);

        if (WRITER_STARTED.compareAndSet(false, true)) {
            Thread t = new Thread(Log4j2SqlWriter::run, "apm-log4j2-sql-writer");
            t.setDaemon(true);
            t.start();
        }
        offer(CREATE_TABLE_SQL());
    }

    /**
     * 记录一条日志为 INSERT 语句。
     *
     * @param level     日志级别
     * @param logger    Logger 名称
     * @param thread    线程名
     * @param traceId   链路 traceId（可能为空）
     * @param spanId    spanId（可能为空）
     * @param message   日志内容（已转义）
     * @param throwable 异常堆栈（已转义，可为空）
     */
    public static void record(String level, String logger, String thread,
                              String traceId, String spanId, String message, String throwable) {
        if (!INITIALIZED.get()) {
            init();
        }
        offer(INSERT_SQL(level, logger, thread, traceId, spanId, message, throwable));
    }

    /** 返回当前 SQL 文件路径（供日志/调试展示）。 */
    public static String filePath() {
        return sqlFilePath != null ? sqlFilePath : "apm-logs.sql";
    }

    public static void flush() {
        // 预留：可被 shutdown hook 调用
    }

    private static void run() {
        PrintWriter writer = null;
        try {
            File f = new File(sqlFilePath);
            File parent = f.getAbsoluteFile().getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            writer = new PrintWriter(new BufferedWriter(new FileWriter(f, true)));
        } catch (Exception e) {
            return;
        }
        try {
            while (true) {
                try {
                    String line = QUEUE.poll(500, TimeUnit.MILLISECONDS);
                    if (line == null) {
                        writer.flush();
                        continue;
                    }
                    writer.println(line);
                    if (QUEUE.isEmpty()) {
                        writer.flush();
                    }
                } catch (InterruptedException e) {
                    break;
                }
            }
        } finally {
            writer.flush();
            writer.close();
        }
    }

    private static void offer(String line) {
        QUEUE.offer(line);
    }

    private static String CREATE_TABLE_SQL() {
        return "-- APM Log4j2 collected log table\n"
                + "CREATE TABLE IF NOT EXISTS apm_log (\n"
                + "  id          BIGINT AUTO_INCREMENT PRIMARY KEY,\n"
                + "  log_time    DATETIME NOT NULL,\n"
                + "  service     VARCHAR(128),\n"
                + "  trace_id    VARCHAR(64),\n"
                + "  span_id     VARCHAR(64),\n"
                + "  level       VARCHAR(16),\n"
                + "  logger      VARCHAR(255),\n"
                + "  thread      VARCHAR(128),\n"
                + "  message     TEXT,\n"
                + "  throwable   TEXT\n"
                + ");";
    }

    private static String INSERT_SQL(String level, String logger, String thread,
                                     String traceId, String spanId, String message, String throwable) {
        String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS").format(new Date());
        StringBuilder sb = new StringBuilder(256);
        sb.append("INSERT INTO apm_log (log_time, service, trace_id, span_id, level, logger, thread, message, throwable) VALUES (")
                .append("'").append(time).append("', ")
                .append("'").append(escape(serviceName())).append("', ")
                .append("'").append(escape(traceId)).append("', ")
                .append("'").append(escape(spanId)).append("', ")
                .append("'").append(escape(level)).append("', ")
                .append("'").append(escape(logger)).append("', ")
                .append("'").append(escape(thread)).append("', ")
                .append("'").append(escape(message)).append("', ")
                .append("'").append(escape(throwable)).append("');");
        return sb.toString();
    }

    /** SQL 单引号转义 */
    private static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("'", "''").replace("\r", " ").replace("\n", "\\n");
    }

    private static String serviceName() {
        String v = System.getProperty("apm.agent.service.name");
        if (v != null && !v.trim().isEmpty()) {
            return v.trim();
        }
        return System.getProperty("apm.service_name", "unknown-service");
    }
}
