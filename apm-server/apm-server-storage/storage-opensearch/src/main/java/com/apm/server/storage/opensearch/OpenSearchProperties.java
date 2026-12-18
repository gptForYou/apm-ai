package com.apm.server.storage.opensearch;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * OpenSearch 存储连接配置
 * <p>
 * 前缀：apm.storage.opensearch
 */
@ConfigurationProperties(prefix = "apm.storage.opensearch")
public class OpenSearchProperties {

    /** 节点地址列表，例如 http://127.0.0.1:9200,http://127.0.0.2:9200 */
    private List<String> uris = new ArrayList<>(java.util.Collections.singletonList("http://127.0.0.1:9200"));

    /** 基本认证用户名（可选，OpenSearch 安全插件） */
    private String username;

    /** 基本认证密码（可选） */
    private String password;

    /** 索引前缀（多环境隔离时使用） */
    private String indexPrefix = "apm-";

    /** 查询单次最多返回条数 */
    private int maxResultWindow = 10000;

    /** 日志查询最多展开的天数（按天索引避免一次查整个月） */
    private int maxLogDays = 31;

    /** 日志索引日期与 TTL 清理使用的时区，默认 Asia/Shanghai */
    private String timeZone = "Asia/Shanghai";

    public List<String> getUris() {
        return uris;
    }

    public void setUris(List<String> uris) {
        this.uris = uris;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getIndexPrefix() {
        return indexPrefix == null || indexPrefix.trim().isEmpty() ? "apm-" : indexPrefix.trim();
    }

    public void setIndexPrefix(String indexPrefix) {
        this.indexPrefix = indexPrefix;
    }

    public int getMaxResultWindow() {
        return maxResultWindow;
    }

    public void setMaxResultWindow(int maxResultWindow) {
        this.maxResultWindow = maxResultWindow;
    }

    public int getMaxLogDays() {
        return maxLogDays;
    }

    public void setMaxLogDays(int maxLogDays) {
        this.maxLogDays = maxLogDays;
    }

    public String getTimeZone() {
        return timeZone;
    }

    public void setTimeZone(String timeZone) {
        this.timeZone = timeZone;
    }

    /** 统一日志索引日期计算与 TTL 清理使用的时区；非法配置回退到 Asia/Shanghai。 */
    public ZoneId zoneId() {
        try {
            return ZoneId.of(timeZone == null || timeZone.trim().isEmpty()
                    ? "Asia/Shanghai" : timeZone.trim());
        } catch (Exception e) {
            return ZoneId.of("Asia/Shanghai");
        }
    }

    /** 日志索引模式，例如 apm-log-* */
    public String logIndexPattern() {
        return getIndexPrefix() + "log-*";
    }

    public String traceIndex() {
        return getIndexPrefix() + "trace";
    }

    public String metricIndex() {
        return getIndexPrefix() + "metric";
    }

    /** 指定日期（yyyy.MM.dd）的日志索引 */
    public String logIndex(String ymd) {
        return getIndexPrefix() + "log-" + ymd;
    }
}