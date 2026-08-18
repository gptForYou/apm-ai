package com.apm.server.config;

import com.apm.server.storage.h2.H2JvmMetricStorage;
import com.apm.server.storage.h2.H2LogStorage;
import com.apm.server.storage.h2.H2TraceStorage;
import com.apm.server.storage.mapper.ApmJvmMetricMapper;
import com.apm.server.storage.mapper.ApmLogMapper;
import com.apm.server.storage.mapper.ApmSpanMapper;
import com.apm.server.storage.mysql.MysqlJvmMetricStorage;
import com.apm.server.storage.mysql.MysqlLogStorage;
import com.apm.server.storage.mysql.MysqlTraceStorage;
import com.apm.server.storage.spi.JvmMetricStorage;
import com.apm.server.storage.spi.LogStorage;
import com.apm.server.storage.spi.TraceStorage;
import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 存储配置 —— 根据 apm.storage.type 选择 H2 或 MySQL，并使用 MyBatis Plus ORM。
 * <p>
 * type=opensearch 时本配置整体跳过，由 storage-opensearch 的 OpenSearchStorageConfig 提供存储 Bean。
 */
@Configuration
@ConditionalOnExpression("'${apm.storage.type:h2}'.equals('h2') || '${apm.storage.type:h2}'.equals('mysql')")
public class StorageConfig {

    @Value("${apm.storage.type:h2}")
    private String storageType;

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(
                "mysql".equalsIgnoreCase(storageType) ? DbType.MYSQL : DbType.H2);
        pagination.setMaxLimit(1000L);
        interceptor.addInnerInterceptor(pagination);
        return interceptor;
    }

    @Bean
    public TraceStorage traceStorage(ApmSpanMapper spanMapper, JdbcTemplate jdbcTemplate) {
        if ("mysql".equalsIgnoreCase(storageType)) {
            MysqlTraceStorage storage = new MysqlTraceStorage(spanMapper, jdbcTemplate);
            storage.init();
            return storage;
        }
        H2TraceStorage storage = new H2TraceStorage(spanMapper, jdbcTemplate);
        storage.init();
        return storage;
    }

    @Bean
    public LogStorage logStorage(ApmLogMapper logMapper, JdbcTemplate jdbcTemplate) {
        if ("mysql".equalsIgnoreCase(storageType)) {
            MysqlLogStorage storage = new MysqlLogStorage(logMapper, jdbcTemplate);
            storage.init();
            return storage;
        }
        H2LogStorage storage = new H2LogStorage(logMapper, jdbcTemplate);
        storage.init();
        return storage;
    }

    @Bean
    public JvmMetricStorage jvmMetricStorage(ApmJvmMetricMapper metricMapper, JdbcTemplate jdbcTemplate) {
        if ("mysql".equalsIgnoreCase(storageType)) {
            MysqlJvmMetricStorage storage = new MysqlJvmMetricStorage(metricMapper, jdbcTemplate);
            storage.init();
            return storage;
        }
        H2JvmMetricStorage storage = new H2JvmMetricStorage(metricMapper, jdbcTemplate);
        storage.init();
        return storage;
    }
}