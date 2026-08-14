package com.apm.common.model;

import lombok.Builder;
import lombok.Data;

import java.io.Serializable;

/**
 * SQL 语句聚合统计模型 —— 数据库监控（Database 页面）单条语句统计
 * <p>
 * 统计维度：数据库实例（实例级）→ 语句级汇总（次数、耗时、错误率）。
 * 参考 SkyWalking statement TopN 分析。
 */
@Data
@Builder
public class SqlStatementDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 数据库类型（mysql / oracle / h2 / postgresql / ...） */
    private String dbType;

    /** 数据库实例名（库名，如 scf6_demo / apm_demo），无法识别时为空 */
    private String dbInstance;

    /** 数据库地址（peer，如 mysql:host:3306/db） */
    private String peer;

    /** SQL 语句（归一化后，去掉绑定参数具体值） */
    private String statement;

    /** 采样到的原始语句样本（带参数版，取最新一条） */
    private String sampleSql;

    /** 执行次数 */
    private long count;

    /** 总耗时（ms） */
    private long totalDuration;

    /** 平均耗时（ms，2 位小数） */
    private double avgDuration;

    /** 最大耗时（ms） */
    private long maxDuration;

    /** 最小耗时（ms） */
    private long minDuration;

    /** 错误次数 */
    private long errorCount;

    /** 最近一次执行时间 */
    private long lastTime;
}