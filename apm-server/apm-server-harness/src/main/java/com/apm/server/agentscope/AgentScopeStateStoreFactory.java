package com.apm.server.agentscope;

import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.state.JsonFileAgentStateStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * 按配置创建 AgentScope 状态存储。
 *
 * <p>Phase 1 可用：memory（默认）/ json-file。redis 扩展因同时引入 Jedis/Redisson/Lettuce
 * 三套客户端且体积/冲突风险未通过 Phase 0 决策门，当前构建不启用；若配置为 redis，
 * 会告警并回退 memory，不影响只读分析。</p>
 *
 * <p>json-file 路径非法/不可写时同样回退 memory，绝不静默写入默认 ~/.agentscope/state。</p>
 */
public class AgentScopeStateStoreFactory {

    private static final Logger log = LoggerFactory.getLogger(AgentScopeStateStoreFactory.class);

    public AgentStateStore create(AgentScopeProperties properties) {
        AgentScopeProperties props = properties == null ? new AgentScopeProperties() : properties;
        String mode = normalizeStateStore(props.getStateStore());
        if ("json-file".equals(mode)) {
            try {
                Path path = resolveStateStorePath(props.getStateStorePath());
                return new JsonFileAgentStateStore(path);
            } catch (Exception e) {
                log.warn("[AgentScope] json-file state store unavailable ({}), falling back to memory",
                        safeMessage(e));
            }
        } else if ("redis".equals(mode)) {
            log.warn("[AgentScope] redis state store is not enabled in this build; falling back to memory");
        }
        return new InMemoryAgentStateStore();
    }

    /**
     * 允许 memory / json-file / redis；非法值回退 memory 并告警。
     */
    public String normalizeStateStore(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        switch (value) {
            case "memory":
            case "json-file":
            case "redis":
                return value;
            default:
                if (!value.isEmpty()) {
                    log.warn("[AgentScope] Invalid state-store '{}', falling back to memory", value);
                }
                return "memory";
        }
    }

    /**
     * 规范化并校验 json-file 根目录：必须为绝对路径、非文件系统根、非用户主目录，
     * 且不得位于源码目录（src/main、src/test 或项目根目录）。
     */
    Path resolveStateStorePath(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            throw new AgentScopeException("state-store-path is blank");
        }
        Path path = Path.of(value).toAbsolutePath().normalize();
        if (path.getParent() == null) {
            throw new AgentScopeException("state-store-path must not be a filesystem root");
        }
        Path userHome = Path.of(System.getProperty("user.home", "")).toAbsolutePath().normalize();
        if (path.equals(userHome)) {
            throw new AgentScopeException("state-store-path must not be the user home directory");
        }
        Path userDir = Path.of(System.getProperty("user.dir", "")).toAbsolutePath().normalize();
        if (path.equals(userDir)) {
            throw new AgentScopeException("state-store-path must not be the project root");
        }
        String normalized = path.toString().replace('\\', '/').toLowerCase(Locale.ROOT);
        if (normalized.contains("/src/main") || normalized.contains("/src/test")
                || normalized.endsWith("/src")) {
            throw new AgentScopeException("state-store-path must not be inside source directories");
        }
        if (isSystemDirectory(path)) {
            throw new AgentScopeException("state-store-path must not be a system directory");
        }
        if (Files.exists(path) && !Files.isDirectory(path)) {
            throw new AgentScopeException("state-store-path exists but is not a directory");
        }
        return path;
    }

    private static boolean isSystemDirectory(Path path) {
        String value = path.toString().replace('\\', '/').toLowerCase(Locale.ROOT);
        return value.startsWith("/etc") || value.startsWith("/usr") || value.startsWith("/bin")
                || value.startsWith("/sbin") || value.startsWith("/proc") || value.startsWith("/sys")
                || value.startsWith("c:/windows") || value.startsWith("c:/program files")
                || value.startsWith("c:/programdata");
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        if (message == null) {
            return error.getClass().getSimpleName();
        }
        return message.length() > 300 ? message.substring(0, 300) : message;
    }
}
