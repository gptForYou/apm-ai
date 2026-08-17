package com.apm.server.diagnose;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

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

    /** 慢方法独立诊断阈值（毫秒）：链路中超过该值的方法单独列出，trace 命令只捕获超过该值的调用 */
    private long slowMethodThresholdMs = 200;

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

    /** 实例注册 TTL（秒），超过该时长无心跳/上报则视为下线并从列表移除 */
    private long instanceTtlSeconds = 90;

    /**
     * 按服务名路由的 Arthas Http API 地址（多服务/多机部署时使用）。
     * key=serviceName，value=http://host:8563；未匹配到则回退 baseUrl。
     * 示例：demo-app: http://127.0.0.1:8563, module-mng: http://192.168.1.10:8563
     */
    private Map<String, String> targets = new HashMap<>();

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

    public long getSlowMethodThresholdMs() {
        return slowMethodThresholdMs;
    }

    public void setSlowMethodThresholdMs(long slowMethodThresholdMs) {
        this.slowMethodThresholdMs = slowMethodThresholdMs;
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

    public long getInstanceTtlSeconds() {
        return instanceTtlSeconds;
    }

    public void setInstanceTtlSeconds(long instanceTtlSeconds) {
        this.instanceTtlSeconds = instanceTtlSeconds;
    }

    public Map<String, String> getTargets() {
        return targets;
    }

    public void setTargets(Map<String, String> targets) {
        this.targets = targets;
    }

    /**
     * 按服务名解析 Arthas Http API 地址；未配置则回退 baseUrl
     */
    public String resolveBaseUrl(String serviceName) {
        if (serviceName != null && targets != null) {
            String url = targets.get(serviceName);
            if (url != null && !url.trim().isEmpty()) {
                return url.trim();
            }
        }
        return baseUrl;
    }
}
