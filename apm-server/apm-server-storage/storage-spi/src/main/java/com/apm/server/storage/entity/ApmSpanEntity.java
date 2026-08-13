package com.apm.server.storage.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * apm_span 表实体 —— 与 MyBatis Plus ORM 映射
 */
@Data
@TableName("apm_span")
public class ApmSpanEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String traceId;
    private String spanId;
    private String parentSpanId;
    private String serviceName;
    private String serviceInstance;
    private String operationName;
    private String spanType;
    private String spanLayer;

    private Long startTime;
    private Long endTime;

    /** is_error 布尔列 */
    @TableField("is_error")
    private Boolean error;

    private String errorKind;
    private String errorClass;
    private String errorMessage;
    private String errorStack;
    private String peer;

    /** tags / logs 以 JSON 字符串存储 */
    private String tags;
    private String logs;
}