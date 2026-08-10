package com.apm.server.storage.h2;

import com.apm.common.model.LogDTO;
import com.apm.server.storage.spi.LogStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;

/**
 * H2 日志存储实现 —— 开发模式 All-in-One 使用
 */
public class H2LogStorage implements LogStorage {

    private static final Logger logger = LoggerFactory.getLogger(H2LogStorage.class);

    private final JdbcTemplate jdbc;

    public H2LogStorage(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void init() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS apm_log (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "service_name VARCHAR(128), " +
                "service_instance VARCHAR(128), " +
                "trace_id VARCHAR(64), " +
                "span_id VARCHAR(32), " +
                "log_time BIGINT, " +
                "log_level VARCHAR(16), " +
                "thread_name VARCHAR(128), " +
                "logger_name VARCHAR(256), " +
                "message CLOB, " +
                "stack_trace CLOB, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP" +
                ")");

        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_log_trace ON apm_log(trace_id)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_log_time ON apm_log(service_name, log_time)");

        logger.info("[Storage-H2] Log tables initialized.");
    }

    @Override
    public void saveLogs(List<LogDTO> logs) {
        if (logs == null || logs.isEmpty()) {
            return;
        }
        String sql = "INSERT INTO apm_log (service_name, service_instance, trace_id, span_id, " +
                "log_time, log_level, thread_name, logger_name, message, stack_trace) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        List<Object[]> batchArgs = new ArrayList<>();
        for (LogDTO log : logs) {
            batchArgs.add(new Object[]{
                    log.getServiceName(),
                    log.getServiceInstance(),
                    log.getTraceId(),
                    log.getSpanId(),
                    log.getTimestamp(),
                    log.getLevel(),
                    log.getThread(),
                    log.getLogger(),
                    log.getMessage(),
                    log.getStackTrace()
            });
        }
        jdbc.batchUpdate(sql, batchArgs);
    }

    @Override
    public List<LogDTO> queryLogs(long startTime, long endTime, String level, String traceId, int limit, int offset) {
        String sql = "SELECT service_name, service_instance, trace_id, span_id, log_time, log_level, " +
                "thread_name, logger_name, message, stack_trace " +
                "FROM apm_log WHERE log_time BETWEEN ? AND ? ";
        List<Object> params = new ArrayList<>();
        params.add(startTime);
        params.add(endTime);

        if (level != null && !level.trim().isEmpty()) {
            sql += "AND log_level = ? ";
            params.add(level.trim().toUpperCase());
        }
        if (traceId != null && !traceId.trim().isEmpty()) {
            sql += "AND trace_id LIKE ? ";
            params.add("%" + traceId + "%");
        }
        sql += "ORDER BY log_time DESC LIMIT ? OFFSET ?";
        params.add(limit);
        params.add(offset);

        return jdbc.query(sql, (rs, rowNum) -> new LogDTO(
                rs.getString("service_name"),
                rs.getString("service_instance"),
                rs.getString("trace_id"),
                rs.getString("span_id"),
                rs.getLong("log_time"),
                rs.getString("log_level"),
                rs.getString("thread_name"),
                rs.getString("logger_name"),
                rs.getString("message"),
                rs.getString("stack_trace")
        ), params.toArray());
    }
}