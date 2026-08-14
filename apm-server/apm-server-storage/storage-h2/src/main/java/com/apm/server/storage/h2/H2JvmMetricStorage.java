package com.apm.server.storage.h2;

import com.apm.server.storage.mapper.ApmJvmMetricMapper;
import com.apm.server.storage.spi.JvmMetricStorage;
import com.apm.server.storage.support.AbstractMybatisJvmMetricStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * H2 JVM 指标存储 —— 开发模式 All-in-One 使用。
 * 数据访问基于 MyBatis Plus，仅此处提供 H2 建表 DDL。
 */
public class H2JvmMetricStorage extends AbstractMybatisJvmMetricStorage implements JvmMetricStorage {

    private static final Logger logger = LoggerFactory.getLogger(H2JvmMetricStorage.class);

    public H2JvmMetricStorage(ApmJvmMetricMapper metricMapper, JdbcTemplate jdbc) {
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
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP" +
                ")");

        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_jvm_metric_time ON apm_jvm_metric(service_name, metric_name, metric_time)");

        logger.info("[Storage-H2] JVM metric tables initialized.");
    }
}