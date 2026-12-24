package com.apm.server.agentscope;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AgentScope/Harness 共享配置（apm.ai.agentscope.*）。
 *
 * <p>仅在 apm.ai.engine=agentscope 时实际生效；切回 legacy 后配置保留但不参与运行。
 * 页面（system-config.json）与配置文件（application.yml / 环境变量 / 系统属性）均可修改，
 * 优先级为系统属性/环境变量 &gt; system-config.json &gt; application.yml，保存后重启生效。</p>
 *
 * <p>redis 复用服务端共享的 `spring.data.redis.*`；redisHost/Port/Database 留空或 0 时使用共享配置。
 * 密码字段可由 SecretStore（key=ai.agentscope.redisPassword）或环境变量
 * APM_AGENTSCOPE_REDIS_PASSWORD 覆盖；未设置时使用 spring.data.redis.password，
 * 不写入 system-config.json，也不会出现在日志中。</p>
 */
@ConfigurationProperties(prefix = "apm.ai.agentscope")
public class AgentScopeProperties {

    /** 状态存储：memory（默认）/ json-file / redis（复用服务端共享 Redis）。 */
    private String stateStore = "memory";
    /** json-file 状态存储根目录。 */
    private String stateStorePath = "./data/agentscope/state";
    /** redis 连接参数；留空/0 时复用服务端共享 spring.data.redis 配置。 */
    private String redisHost = "";
    private int redisPort = 0;
    private int redisDatabase = 0;
    /** 密钥字段，只来自 SecretStore/环境变量。 */
    private String redisPassword = "";
    /** 沙箱：none（默认）/ docker。仅作为 filesystem/workspace 隔离后端。 */
    private String sandbox = "none";
    /** Docker 镜像，默认 ubuntu:22.04。 */
    private String sandboxImage = "ubuntu:22.04";

    public String getStateStore() {
        return stateStore;
    }

    public void setStateStore(String stateStore) {
        this.stateStore = stateStore;
    }

    public String getStateStorePath() {
        return stateStorePath;
    }

    public void setStateStorePath(String stateStorePath) {
        this.stateStorePath = stateStorePath;
    }

    public String getRedisHost() {
        return redisHost;
    }

    public void setRedisHost(String redisHost) {
        this.redisHost = redisHost;
    }

    public int getRedisPort() {
        return redisPort;
    }

    public void setRedisPort(int redisPort) {
        this.redisPort = redisPort;
    }

    public int getRedisDatabase() {
        return redisDatabase;
    }

    public void setRedisDatabase(int redisDatabase) {
        this.redisDatabase = redisDatabase;
    }

    public String getRedisPassword() {
        return redisPassword;
    }

    public void setRedisPassword(String redisPassword) {
        this.redisPassword = redisPassword;
    }

    public String getSandbox() {
        return sandbox;
    }

    public void setSandbox(String sandbox) {
        this.sandbox = sandbox;
    }

    public String getSandboxImage() {
        return sandboxImage;
    }

    public void setSandboxImage(String sandboxImage) {
        this.sandboxImage = sandboxImage;
    }
}
