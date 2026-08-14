package com.apm.server.storage.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * apm_jvm_metric 表实体 —— 与 MyBatis Plus ORM 映射
 */
@Data
@TableName("apm_jvm_metric")
public class ApmJvmMetricEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String serviceName;
    private String serviceInstance;

    /** 指标名，如 jvm.memory.heap.used */
    @TableField("metric_name")
    private String metricName;

    @TableField("metric_value")
    private Double metricValue;

    /** 采样时间戳(ms) */
    @TableField("metric_time")
    private Long metricTime;

    /** tags 以 JSON 字符串存储 */
    private String tags;
}