package com.apm.server.storage.mysql;

import com.apm.server.storage.mapper.ApmSpanMapper;
import com.apm.server.storage.spi.TraceStorage;
import com.apm.server.storage.support.AbstractMybatisTraceStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * MySQL Trace 存储 —— 生产模式使用。
 * 数据访问基于 MyBatis Plus，仅此处提供 MySQL 建表 DDL。
 */
public class MysqlTraceStorage extends AbstractMybatisTraceStorage implements TraceStorage {

    private static final Logger logger = LoggerFactory.getLogger(MysqlTraceStorage.class);

    public MysqlTraceStorage(ApmSpanMapper spanMapper, JdbcTemplate jdbc) {
        super(spanMapper, jdbc);
    }

    @Override
    public void init() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS apm_span (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "trace_id VARCHAR(64) NOT NULL, " +
                "span_id VARCHAR(32) NOT NULL, " +
                "parent_span_id VARCHAR(32), " +
                "service_name VARCHAR(128), " +
                "service_instance VARCHAR(128), " +
                "operation_name VARCHAR(512), " +
                "span_type VARCHAR(16), " +
                "span_layer VARCHAR(16), " +
                "start_time BIGINT, " +
                "end_time BIGINT, " +
                "is_error TINYINT(1) DEFAULT 0, " +
                "error_kind VARCHAR(128), " +
                "error_class VARCHAR(256), " +
                "error_message VARCHAR(2000), " +
                "error_stack TEXT, " +
                "peer VARCHAR(256), " +
                "tags TEXT, " +
                "logs TEXT, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "INDEX idx_trace(trace_id), " +
                "INDEX idx_service_time(service_name, start_time)" +
                ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");

        String[] addCols = {
                "ALTER TABLE apm_span ADD COLUMN error_kind VARCHAR(128)",
                "ALTER TABLE apm_span ADD COLUMN error_class VARCHAR(256)",
                "ALTER TABLE apm_span ADD COLUMN error_message VARCHAR(2000)",
                "ALTER TABLE apm_span ADD COLUMN error_stack TEXT"
        };
        for (String ddl : addCols) {
            try {
                jdbc.execute(ddl);
            } catch (Exception ignore) {
                // 已存在则忽略
            }
        }

        logger.info("[Storage-MySQL] Tables initialized.");
    }
}