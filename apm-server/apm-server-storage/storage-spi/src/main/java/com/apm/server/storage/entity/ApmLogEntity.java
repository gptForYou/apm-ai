package com.apm.server.storage.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * apm_log 表实体 —— 与 MyBatis Plus ORM 映射
 */
@Data
@TableName("apm_log")
public class ApmLogEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String serviceName;
    private String serviceInstance;
    private String traceId;
    private String spanId;

    @TableField("log_time")
    private Long logTime;

    @TableField("log_level")
    private String logLevel;

    @TableField("thread_name")
    private String threadName;

    @TableField("logger_name")
    private String loggerName;

    private String message;

    @TableField("stack_trace")
    private String stackTrace;
}