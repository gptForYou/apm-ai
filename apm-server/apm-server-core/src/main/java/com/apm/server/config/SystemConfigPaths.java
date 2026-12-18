package com.apm.server.config;

/**
 * 配置文件路径解析（SystemConfigService 与 EnvironmentPostProcessor 共用）。
 */
public final class SystemConfigPaths {

    public static final String CONFIG_FILE_PROPERTY = "apm.system-config.file";
    public static final String DEFAULT_CONFIG_FILE = "system-config.json";

    private SystemConfigPaths() {}

    public static java.io.File resolveConfigFile() {
        String override = System.getProperty(CONFIG_FILE_PROPERTY);
        if (override != null && !override.trim().isEmpty()) {
            return new java.io.File(override.trim());
        }
        return new java.io.File(DEFAULT_CONFIG_FILE);
    }
}
