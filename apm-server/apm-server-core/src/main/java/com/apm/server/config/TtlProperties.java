package com.apm.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * TTL 数据保留配置 —— 控制 Trace / Log / Metric 的过期清理策略。
 * <p>
 * 配置前缀：apm.ttl
 */
@ConfigurationProperties(prefix = "apm.ttl")
public class TtlProperties {

    /** 是否启用定时清理 */
    private boolean enabled = false;

    /** 数据保留天数（超过此天数的数据将被删除） */
    private int retentionDays = 7;

    /** 清理任务执行间隔（小时） */
    private int cleanupIntervalHours = 6;

    /** 单次清理每个数据类型最大删除行数（防止长时间 GC，0 表示不限制） */
    private int batchSize = 10000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getRetentionDays() {
        return retentionDays;
    }

    public void setRetentionDays(int retentionDays) {
        this.retentionDays = retentionDays;
    }

    public int getCleanupIntervalHours() {
        return cleanupIntervalHours;
    }

    public void setCleanupIntervalHours(int cleanupIntervalHours) {
        this.cleanupIntervalHours = cleanupIntervalHours;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }
}
