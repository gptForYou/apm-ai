package com.apm.server.diagnose;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Arthas 诊断模块配置
 * <p>
 * 前缀：apm.diagnose
 */
@Component
@ConfigurationProperties(prefix = "apm.diagnose")
public class ArthasDiagnoseProperties {

    /** 诊断模块总开关 */
    private boolean enabled = true;

    /** Arthas Http API 地址（agent 监听端口，默认 8563） */
    private String baseUrl = "http://127.0.0.1:8563";

    /** 单条命令同步执行超时（毫秒） */
    private long execTimeoutMs = 15000;

    /** 自动诊断开关 */
    private boolean autoEnabled = true;

    /** 慢 Trace 判定阈值（毫秒） */
    private long slowThresholdMs = 2000;

    /** 异常 Trace 自动诊断开关 */
    private boolean errorAutoDiagnose = true;

    /** 自动诊断限流：每分钟最多执行的命令数 */
    private int autoRateLimitPerMinute = 6;

    /** 手动诊断限流：每分钟最多执行的命令数 */
    private int manualRateLimitPerMinute = 30;

    /** 诊断结果内存保留条数 */
    private int maxResults = 200;

    /** 轮询窗口（毫秒），自动诊断每次向前扫描的时间段 */
    private long pollWindowMs = 30000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public long getExecTimeoutMs() {
        return execTimeoutMs;
    }

    public void setExecTimeoutMs(long execTimeoutMs) {
        this.execTimeoutMs = execTimeoutMs;
    }

    public boolean isAutoEnabled() {
        return autoEnabled;
    }

    public void setAutoEnabled(boolean autoEnabled) {
        this.autoEnabled = autoEnabled;
    }

    public long getSlowThresholdMs() {
        return slowThresholdMs;
    }

    public void setSlowThresholdMs(long slowThresholdMs) {
        this.slowThresholdMs = slowThresholdMs;
    }

    public boolean isErrorAutoDiagnose() {
        return errorAutoDiagnose;
    }

    public void setErrorAutoDiagnose(boolean errorAutoDiagnose) {
        this.errorAutoDiagnose = errorAutoDiagnose;
    }

    public int getAutoRateLimitPerMinute() {
        return autoRateLimitPerMinute;
    }

    public void setAutoRateLimitPerMinute(int autoRateLimitPerMinute) {
        this.autoRateLimitPerMinute = autoRateLimitPerMinute;
    }

    public int getManualRateLimitPerMinute() {
        return manualRateLimitPerMinute;
    }

    public void setManualRateLimitPerMinute(int manualRateLimitPerMinute) {
        this.manualRateLimitPerMinute = manualRateLimitPerMinute;
    }

    public int getMaxResults() {
        return maxResults;
    }

    public void setMaxResults(int maxResults) {
        this.maxResults = maxResults;
    }

    public long getPollWindowMs() {
        return pollWindowMs;
    }

    public void setPollWindowMs(long pollWindowMs) {
        this.pollWindowMs = pollWindowMs;
    }
}
