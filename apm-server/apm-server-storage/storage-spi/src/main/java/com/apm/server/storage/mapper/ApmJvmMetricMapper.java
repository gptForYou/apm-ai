package com.apm.server.storage.mapper;

import com.apm.server.storage.entity.ApmJvmMetricEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * apm_jvm_metric 表 Mapper —— MyBatis Plus ORM 数据访问
 */
@Mapper
public interface ApmJvmMetricMapper extends BaseMapper<ApmJvmMetricEntity> {

    /**
     * 批量插入 JVM 指标（SQL 见 mapper/ApmJvmMetricMapper.xml）
     */
    int batchInsertMetrics(@Param("list") List<ApmJvmMetricEntity> list);
}