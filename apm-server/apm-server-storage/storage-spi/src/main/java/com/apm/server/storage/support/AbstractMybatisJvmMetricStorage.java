package com.apm.server.storage.support;

import com.apm.common.model.JvmMetricDTO;
import com.apm.server.storage.entity.ApmJvmMetricEntity;
import com.apm.server.storage.mapper.ApmJvmMetricMapper;
import com.apm.server.storage.spi.JvmMetricStorage;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 基于 MyBatis Plus 的 JVM 指标存储抽象实现。
 * 数据访问全部通过 ApmJvmMetricMapper 完成，子类仅需提供建表 DDL。
 */
public abstract class AbstractMybatisJvmMetricStorage implements JvmMetricStorage {

    protected final ApmJvmMetricMapper metricMapper;
    protected final JdbcTemplate jdbc;

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    public AbstractMybatisJvmMetricStorage(ApmJvmMetricMapper metricMapper, JdbcTemplate jdbc) {
        this.metricMapper = metricMapper;
        this.jdbc = jdbc;
    }

    @Override
    public void saveMetrics(List<JvmMetricDTO> metrics) {
        if (metrics == null || metrics.isEmpty()) {
            return;
        }
        List<ApmJvmMetricEntity> entities = new ArrayList<>();
        for (JvmMetricDTO metric : metrics) {
            ApmJvmMetricEntity e = new ApmJvmMetricEntity();
            e.setServiceName(metric.getServiceName());
            e.setServiceInstance(metric.getServiceInstance());
            e.setMetricName(metric.getName());
            e.setMetricValue(metric.getValue());
            e.setMetricTime(metric.getTimestamp());
            e.setTags(mapToJson(metric.getTags()));
            entities.add(e);
        }
        metricMapper.batchInsertMetrics(entities);
    }

    @Override
    public List<JvmMetricDTO> queryMetrics(long startTime, long endTime, String serviceName, String name, int limit, int offset) {
        LambdaQueryWrapper<ApmJvmMetricEntity> wrapper = buildWrapper(startTime, endTime, serviceName, name);
        wrapper.orderByAsc(ApmJvmMetricEntity::getMetricTime);
        Page<ApmJvmMetricEntity> page = new Page<>(offset / Math.max(limit, 1) + 1, Math.max(limit, 1));
        IPage<ApmJvmMetricEntity> result = metricMapper.selectPage(page, wrapper);
        return result.getRecords().stream().map(this::toDto).collect(Collectors.toList());
    }

    @Override
    public long countMetrics(long startTime, long endTime, String serviceName, String name) {
        LambdaQueryWrapper<ApmJvmMetricEntity> wrapper = buildWrapper(startTime, endTime, serviceName, name);
        return metricMapper.selectCount(wrapper);
    }

    @Override
    public void deleteBefore(long cutoffTime) {
        int deleted = jdbc.update("DELETE FROM apm_jvm_metric WHERE metric_time < ?", cutoffTime);
        if (deleted > 0) {
            org.slf4j.LoggerFactory.getLogger(AbstractMybatisJvmMetricStorage.class)
                    .info("[Storage] TTL metric cleanup done, deleted {} rows before={}", deleted, cutoffTime);
        }
    }

    @Override
    public List<String> listServices() {
        return metricMapper.selectList(null).stream()
                .map(ApmJvmMetricEntity::getServiceName)
                .distinct()
                .sorted()
                .collect(Collectors.toList());
    }

    private LambdaQueryWrapper<ApmJvmMetricEntity> buildWrapper(long startTime, long endTime, String serviceName, String name) {
        LambdaQueryWrapper<ApmJvmMetricEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.ge(ApmJvmMetricEntity::getMetricTime, startTime)
                .le(ApmJvmMetricEntity::getMetricTime, endTime);
        if (serviceName != null && !serviceName.trim().isEmpty()) {
            wrapper.eq(ApmJvmMetricEntity::getServiceName, serviceName.trim());
        }
        if (name != null && !name.trim().isEmpty()) {
            wrapper.eq(ApmJvmMetricEntity::getMetricName, name.trim());
        }
        return wrapper;
    }

    private JvmMetricDTO toDto(ApmJvmMetricEntity e) {
        JvmMetricDTO dto = new JvmMetricDTO();
        dto.setId(e.getId());
        dto.setServiceName(e.getServiceName());
        dto.setServiceInstance(e.getServiceInstance());
        dto.setName(e.getMetricName());
        dto.setValue(e.getMetricValue() == null ? 0 : e.getMetricValue());
        dto.setTimestamp(e.getMetricTime() == null ? 0 : e.getMetricTime());
        dto.setTags(jsonToMap(e.getTags()));
        return dto;
    }

    private Map<String, String> jsonToMap(String json) {
        if (json == null || json.equals("{}")) return new HashMap<>();
        try {
            return OBJECT_MAPPER.readValue(json, new TypeReference<Map<String, String>>() {
            });
        } catch (Exception e) {
            return new HashMap<>();
        }
    }

    private String mapToJson(Map<String, String> map) {
        if (map == null || map.isEmpty()) return "{}";
        try {
            return OBJECT_MAPPER.writeValueAsString(map);
        } catch (Exception e) {
            return "{}";
        }
    }
}