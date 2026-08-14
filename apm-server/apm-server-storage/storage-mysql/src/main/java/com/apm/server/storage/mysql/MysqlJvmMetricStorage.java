package com.apm.server.storage.mysql;

import com.apm.server.storage.mapper.ApmJvmMetricMapper;
import com.apm.server.storage.spi.JvmMetricStorage;
import com.apm.server.storage.support.AbstractMybatisJvmMetricStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * MySQL JVM 指标存储 —— 生产模式使用。
 * 数据访问基于 MyBatis Plus，仅此处提供 MySQL 建表 DDL。
 */
public class MysqlJvmMetricStorage extends AbstractMybatisJvmMetricStorage implements JvmMetricStorage {

    private static final Logger logger = LoggerFactory.getLogger(MysqlJvmMetricStorage.class);

    public MysqlJvmMetricStorage(ApmJvmMetricMapper metricMapper, JdbcTemplate jdbc) {
        super(metricMapper, jdbc);
    }

    @Override
    public void init() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS apm_jvm_metric (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "service_name VARCHAR(128), " +
                "service_instance VARCHAR(128), " +
                "metric_name VARCHAR(128), " +
                "metric_value DOUBLE, " +
                "metric_time BIGINT, " +
                "tags VARCHAR(1024), " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "INDEX idx_jvm_metric_time(service_name, metric_name, metric_time)" +
                ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");

        logger.info("[Storage-MySQL] JVM metric tables initialized.");
    }
}