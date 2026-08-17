package com.apm.agent.config;

import com.apm.common.constants.ApmConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.util.Properties;

/**
 * Agent 配置加载（两级覆盖：JVM -D 参数 > apm-config.properties 文件）
 */
public class AgentConfig {

    private static final Logger logger = LoggerFactory.getLogger(AgentConfig.class);
    private static final String CONFIG_FILE = "apm-config.properties";

    private String serviceName;
    private String backendUrl;
    private double sampleRate;
    private int maxSpanCount;
    private int reportBatchSize;
    private long reportIntervalMs;
    private String ignoreSuffix;
    private String pluginsDisabled;
    /** 业务包扫描路径（逗号分隔），用于 ServicePlugin 自动扫描 @Service/@Controller */
    private String scanPackages;

    /** 是否在 Agent 内自动 attach Arthas（按需诊断用） */
    private boolean arthasEnabled;

    /** Arthas Http API 端口 */
    private int arthasPort;

    /** Arthas telnet 端口（默认自动取 arthasPort - 4905，保证多应用互不冲突） */
    private int arthasTelnetPort;

    /** Arthas 安装目录（含 arthas-boot.jar），为空则从 classpath 资源尝试 */
    private String arthasHome;

    /** 启用 arthas 的 Java 可执行文件（需含 tools.jar 即 JDK），为空则取 JAVA_HOME，再回退当前 java.home */
    private String arthasJava;

    private AgentConfig() {}

    public static AgentConfig load() {
        AgentConfig config = new AgentConfig();
        Properties fileProps = loadFromFile();

        // 支持两种 key：apm.backend_url（原）和 apm.agent.server.address（直观别名）
        String backend = get("apm.backend_url", fileProps, null);
        if (backend == null || backend.isEmpty()) {
            backend = get("apm.agent.server.address", fileProps, null);
        }
        if (backend == null || backend.isEmpty()) {
            backend = "localhost:" + ApmConstants.DEFAULT_GRPC_PORT;
        }

        config.serviceName = get("apm.agent.service.name", fileProps, "unknown-service");
        config.backendUrl = backend;
        config.sampleRate = Double.parseDouble(get("apm.sample_rate", fileProps, String.valueOf(ApmConstants.DEFAULT_SAMPLE_RATE)));
        config.maxSpanCount = Integer.parseInt(get("apm.max_span_count", fileProps, String.valueOf(ApmConstants.DEFAULT_MAX_SPAN_COUNT)));
        config.reportBatchSize = Integer.parseInt(get("apm.report_batch_size", fileProps, String.valueOf(ApmConstants.DEFAULT_REPORT_BATCH_SIZE)));
        config.reportIntervalMs = Long.parseLong(get("apm.report_interval_ms", fileProps, String.valueOf(ApmConstants.DEFAULT_REPORT_INTERVAL_MS)));
        config.ignoreSuffix = get("apm.ignore_suffix", fileProps, ".jpg,.css,.js,.png,.gif,.ico");
        config.pluginsDisabled = get("apm.plugins_disabled", fileProps, "");
        config.scanPackages = get("apm.agent.scan.packages", fileProps, "");
        config.arthasEnabled = Boolean.parseBoolean(get("apm.agent.arthas.enabled", fileProps, "false"));
        config.arthasPort = Integer.parseInt(get("apm.agent.arthas.port", fileProps, "8563"));
        int telnet = Integer.parseInt(get("apm.agent.arthas.telnet-port", fileProps, "0"));
        config.arthasTelnetPort = telnet > 0 ? telnet : Math.max(3658, config.arthasPort - 4905);
        config.arthasHome = get("apm.agent.arthas.home", fileProps, "");
        config.arthasJava = get("apm.agent.arthas.java", fileProps, "");

        return config;
    }

    /**
     * 优先取 JVM -D 参数，其次取配置文件
     */
    private static String get(String key, Properties fileProps, String defaultValue) {
        String sysVal = System.getProperty(key);
        if (sysVal != null && !sysVal.isEmpty()) {
            return sysVal;
        }
        String fileVal = fileProps.getProperty(key);
        if (fileVal != null && !fileVal.isEmpty()) {
            return fileVal;
        }
        return defaultValue;
    }

    private static Properties loadFromFile() {
        Properties props = new Properties();
        try (InputStream is = AgentConfig.class.getClassLoader().getResourceAsStream(CONFIG_FILE)) {
            if (is != null) {
                props.load(is);
                logger.info("[APM-Agent] Loaded config from {}", CONFIG_FILE);
            }
        } catch (Exception e) {
            logger.warn("[APM-Agent] Failed to load {}, using defaults.", CONFIG_FILE);
        }
        return props;
    }

    public boolean isPluginDisabled(String pluginName) {
        if (pluginsDisabled == null || pluginsDisabled.isEmpty()) {
            return false;
        }
        for (String name : pluginsDisabled.split(",")) {
            if (name.trim().equalsIgnoreCase(pluginName)) {
                return true;
            }
        }
        return false;
    }

    public boolean shouldIgnore(String uri) {
        if (uri == null || ignoreSuffix == null || ignoreSuffix.isEmpty()) {
            return false;
        }
        String lower = uri.toLowerCase();
        for (String suffix : ignoreSuffix.split(",")) {
            if (lower.endsWith(suffix.trim())) {
                return true;
            }
        }
        return false;
    }

    // --- Getters ---
    public String getServiceName() { return serviceName; }
    public String getBackendUrl() { return backendUrl; }
    public double getSampleRate() { return sampleRate; }
    public int getMaxSpanCount() { return maxSpanCount; }
    public int getReportBatchSize() { return reportBatchSize; }
    public long getReportIntervalMs() { return reportIntervalMs; }
    public String getIgnoreSuffix() { return ignoreSuffix; }
    public String getScanPackages() { return scanPackages; }
    public boolean isArthasEnabled() { return arthasEnabled; }
    public int getArthasPort() { return arthasPort; }
    public int getArthasTelnetPort() { return arthasTelnetPort; }
    public String getArthasHome() { return arthasHome; }
    public String getArthasJava() { return arthasJava; }
}
