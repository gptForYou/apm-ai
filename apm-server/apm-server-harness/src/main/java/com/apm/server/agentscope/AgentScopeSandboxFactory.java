package com.apm.server.agentscope;

import io.agentscope.harness.agent.filesystem.spec.SandboxFilesystemSpec;
import io.agentscope.harness.agent.sandbox.impl.docker.DockerFilesystemSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * 按配置创建沙箱 filesystem spec。
 *
 * <p>none（默认）返回 null，不创建 spec、不调用 Docker；docker 仅作为 filesystem/workspace
 * 隔离后端，不改变 Phase 1 的只读工具白名单，也不会因此开放 shell/文件写/Git 写权限。</p>
 */
public class AgentScopeSandboxFactory {

    private static final Logger log = LoggerFactory.getLogger(AgentScopeSandboxFactory.class);

    public SandboxFilesystemSpec create(AgentScopeProperties properties) {
        AgentScopeProperties props = properties == null ? new AgentScopeProperties() : properties;
        String mode = normalizeSandbox(props.getSandbox());
        if (!"docker".equals(mode)) {
            return null;
        }
        String image = props.getSandboxImage() == null ? "" : props.getSandboxImage().trim();
        if (image.isEmpty()) {
            image = "ubuntu:22.04";
            log.warn("[AgentScope] sandbox-image is blank, using default ubuntu:22.04");
        }
        return new DockerFilesystemSpec().image(image);
    }

    public String normalizeSandbox(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        switch (value) {
            case "none":
            case "docker":
                return value;
            default:
                if (!value.isEmpty()) {
                    log.warn("[AgentScope] Invalid sandbox '{}', falling back to none", value);
                }
                return "none";
        }
    }

    /**
     * 快速检查宿主机 docker CLI 是否可用。不可用时调用方应按受控失败回退 Legacy，
     * 不允许静默改用本机可写文件系统。
     */
    public boolean isDockerAvailable() {
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder("docker", "version", "--format", "{{.Server.Version}}");
            builder.redirectErrorStream(true);
            process = builder.start();
            boolean finished = process.waitFor(5, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                log.warn("[AgentScope] docker CLI check timed out");
                return false;
            }
            return process.exitValue() == 0;
        } catch (Exception e) {
            log.warn("[AgentScope] docker CLI is not available: {}", safeMessage(e));
            return false;
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        if (message == null) {
            return error.getClass().getSimpleName();
        }
        return message.length() > 300 ? message.substring(0, 300) : message;
    }
}
