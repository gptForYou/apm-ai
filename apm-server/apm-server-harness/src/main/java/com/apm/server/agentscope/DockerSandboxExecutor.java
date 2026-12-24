package com.apm.server.agentscope;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 在 Docker 沙箱内执行修复命令。
 *
 * <p>仅挂载调用方提供的临时工作目录到容器 `/workspace`，不挂载宿主机仓库、
 * Docker socket 或敏感目录；命令通过 `sh -lc` 执行，可包含 Shell/文件修改操作。
 * 仅在 `ai.autonomy.stage=autonomous` 且 `apm.ai.agentscope.sandbox=docker` 时由修复流水线使用。</p>
 */
public class DockerSandboxExecutor {

    private static final Logger log = LoggerFactory.getLogger(DockerSandboxExecutor.class);

    private final AgentScopeSandboxFactory sandboxFactory;

    public DockerSandboxExecutor(AgentScopeSandboxFactory sandboxFactory) {
        this.sandboxFactory = sandboxFactory;
    }

    public boolean isAvailable() {
        return sandboxFactory != null && sandboxFactory.isDockerAvailable();
    }

    /**
     * 在容器内执行命令。工作目录必须是非敏感临时目录。
     */
    public ExecutionResult run(Path workspace, String image, String command, long timeoutMs)
            throws IOException, InterruptedException {
        if (workspace == null || !Files.isDirectory(workspace)) {
            throw new IllegalArgumentException("sandbox workspace must be an existing directory");
        }
        if (image == null || image.trim().isEmpty()) {
            throw new IllegalArgumentException("sandbox image must not be blank");
        }
        if (command == null || command.trim().isEmpty()) {
            throw new IllegalArgumentException("sandbox command must not be blank");
        }
        long timeout = Math.max(1000L, timeoutMs);
        String containerName = "apm-fix-" + UUID.randomUUID().toString().replace("-", "");
        Path outputFile = Files.createTempFile("apm-fix-sandbox-", ".log");
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(
                    "docker", "run", "--rm",
                    "--name", containerName,
                    "-v", workspace.toAbsolutePath().normalize() + ":/workspace",
                    "-w", "/workspace",
                    image.trim(),
                    "sh", "-lc", command.trim());
            builder.redirectErrorStream(true);
            builder.redirectOutput(outputFile.toFile());
            process = builder.start();
            boolean finished = process.waitFor(timeout, TimeUnit.MILLISECONDS);
            String output = readOutput(outputFile);
            if (!finished) {
                process.destroyForcibly();
                removeContainer(containerName);
                throw new IllegalStateException("Sandbox command timed out after " + timeout + "ms\n" + output);
            }
            int exitCode = process.exitValue();
            if (exitCode != 0) {
                log.warn("[FixSandbox] command failed with exit code {}", exitCode);
            }
            return new ExecutionResult(exitCode, output);
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
                removeContainer(containerName);
            }
            try {
                Files.deleteIfExists(outputFile);
            } catch (IOException ignored) {
                // best effort
            }
        }
    }

    private static String readOutput(Path outputFile) {
        try {
            String output = Files.readString(outputFile, StandardCharsets.UTF_8);
            if (output.length() > 20000) {
                return output.substring(0, 20000) + "\n...(truncated)";
            }
            return output;
        } catch (IOException e) {
            return "";
        }
    }

    private static void removeContainer(String containerName) {
        try {
            Process cleanup = new ProcessBuilder("docker", "rm", "-f", containerName)
                    .redirectErrorStream(true)
                    .start();
            cleanup.waitFor(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            // best effort
        }
    }

    public static final class ExecutionResult {
        private final int exitCode;
        private final String output;

        public ExecutionResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output == null ? "" : output;
        }

        public int getExitCode() {
            return exitCode;
        }

        public String getOutput() {
            return output;
        }

        public boolean isSuccess() {
            return exitCode == 0;
        }
    }
}
