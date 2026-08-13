package com.apm.server.storage.h2;

import com.apm.server.storage.mapper.ApmLogMapper;
import com.apm.server.storage.spi.LogStorage;
import com.apm.server.storage.support.AbstractMybatisLogStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * H2 日志存储 —— 开发模式 All-in-One 使用。
 * 数据访问基于 MyBatis Plus，仅此处提供 H2 建表 DDL。
 */
public class H2LogStorage extends AbstractMybatisLogStorage implements LogStorage {

    private static final Logger logger = LoggerFactory.getLogger(H2LogStorage.class);

    public H2LogStorage(ApmLogMapper logMapper, JdbcTemplate jdbc) {
        super(logMapper, jdbc);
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
}