package com.apm.server.storage.mysql;

import com.apm.server.storage.mapper.ApmLogMapper;
import com.apm.server.storage.spi.LogStorage;
import com.apm.server.storage.support.AbstractMybatisLogStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * MySQL 日志存储 —— 生产模式使用。
 * 数据访问基于 MyBatis Plus，仅此处提供 MySQL 建表 DDL。
 */
public class MysqlLogStorage extends AbstractMybatisLogStorage implements LogStorage {

    private static final Logger logger = LoggerFactory.getLogger(MysqlLogStorage.class);

    public MysqlLogStorage(ApmLogMapper logMapper, JdbcTemplate jdbc) {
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
                "message TEXT, " +
                "stack_trace TEXT, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "INDEX idx_log_trace(trace_id), " +
                "INDEX idx_log_time(service_name, log_time)" +
                ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");

        logger.info("[Storage-MySQL] Log tables initialized.");
    }
}