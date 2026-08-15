package com.apm.server.diagnose;

import lombok.Builder;
import lombok.Data;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Arthas 实例注册表 —— 由 Agent 上报的 Trace 元数据维护（按服务实例自动注册）。
 * <p>
 * key = serviceName@instanceId。每个实例记录主机 IP 与自attach 的 Arthas Http API 地址，
 * 供诊断按「traceId → 实例」路由到正确的 Arthas，而无需手配。
 */
@Component
public class ArthasInstanceRegistry {

    private static final Logger logger = LoggerFactory.getLogger(ArthasInstanceRegistry.class);

    @Data
    @Builder
    public static class InstanceInfo {
        private String serviceName;
        private String instanceId;
        private String host;
        private String arthasUrl;
        private long lastSeen;
    }

    private final ConcurrentMap<String, InstanceInfo> registry = new ConcurrentHashMap<>();

    /**
     * 由一次 Trace 上报更新实例信息
     */
    public void register(String serviceName, String instanceId, String host, String arthasUrl) {
        if (serviceName == null || serviceName.trim().isEmpty()) {
            return;
        }
        String key = key(serviceName, instanceId);
        InstanceInfo info = InstanceInfo.builder()
                .serviceName(serviceName)
                .instanceId(instanceId == null ? "" : instanceId)
                .host(host == null ? "" : host)
                .arthasUrl(arthasUrl == null ? "" : arthasUrl)
                .lastSeen(System.currentTimeMillis())
                .build();
        registry.put(key, info);
    }

    public InstanceInfo get(String serviceName, String instanceId) {
        if (serviceName == null) return null;
        return registry.get(key(serviceName, instanceId));
    }

    /**
     * 按服务名取最近一个实例（无 instanceId 时兜底）
     */
    public InstanceInfo getByService(String serviceName) {
        if (serviceName == null) return null;
        InstanceInfo best = null;
        for (InstanceInfo info : registry.values()) {
            if (serviceName.equals(info.getServiceName())) {
                if (best == null || info.getLastSeen() > best.getLastSeen()) {
                    best = info;
                }
            }
        }
        return best;
    }

    public List<InstanceInfo> list() {
        return new ArrayList<>(registry.values());
    }

    private String key(String serviceName, String instanceId) {
        return serviceName + "@" + (instanceId == null ? "" : instanceId);
    }
}
