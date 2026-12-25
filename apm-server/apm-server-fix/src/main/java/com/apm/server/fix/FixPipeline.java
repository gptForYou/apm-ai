package com.apm.server.fix;

import com.apm.server.agentscope.AgentScopeProperties;
import com.apm.server.agentscope.DockerSandboxExecutor;
import com.apm.server.ai.AiProperties;
import com.apm.server.fix.dto.FixProposal;
import com.apm.server.fix.dto.FixResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * 修复流水线 —— 编排完整修复流程：分支 → patch → 编译 → commit → push
 */
public class FixPipeline {

    private static final Logger log = LoggerFactory.getLogger(FixPipeline.class);

    private final GitService gitService;
    private final FixProperties props;
    private final AiProperties aiProperties;
    private final AgentScopeProperties agentScopeProperties;
    private final DockerSandboxExecutor sandboxExecutor;

    /** 内存存储修复任务状态 */
    private final ConcurrentHashMap<String, FixResult> results = new ConcurrentHashMap<>();

    public FixPipeline(GitService gitService, FixProperties props) {
        this(gitService, props, null, null, null);
    }

    public FixPipeline(GitService gitService, FixProperties props,
                       AiProperties aiProperties,
                       AgentScopeProperties agentScopeProperties,
                       DockerSandboxExecutor sandboxExecutor) {
        this.gitService = gitService;
        this.props = props;
        this.aiProperties = aiProperties;
        this.agentScopeProperties = agentScopeProperties;
        this.sandboxExecutor = sandboxExecutor;
    }

    /**
     * 执行修复流水线（同步）
     */
    public FixResult execute(String proposalId, FixProposal proposal, String repoUrl, String branch) {
        FixResult result = new FixResult();
        result.setProposalId(proposalId);
        result.setStatus("EXECUTING");
        result.setStartTime(System.currentTimeMillis());
        results.put(proposalId, result);

        File repoDir = null;
        Path sandboxDir = null;
        try {
            // Step 1: 确保仓库就绪
            log.info("[FixPipeline] Step 1: Ensuring repository");
            repoDir = gitService.ensureRepository(repoUrl, branch);

            // Step 2: 创建修复分支
            String fixBranch;
            if (props.getPush().isCreateBranch()) {
                String suffix = proposalId.replaceAll("[^A-Za-z0-9._-]", "-");
                if (suffix.length() > 40) {
                    suffix = suffix.substring(0, 40);
                }
                fixBranch = props.getPush().getBranchPrefix() + "-" + suffix;
                log.info("[FixPipeline] Step 2: Creating branch {}", fixBranch);
                gitService.createBranch(repoDir, fixBranch);
            } else {
                fixBranch = gitService.getCurrentBranch(repoDir);
            }
            result.setBranch(fixBranch);

            File workDir = repoDir;
            if (isDockerSandboxEnabled()) {
                if (sandboxExecutor == null) {
                    throw new IllegalStateException("Docker sandbox is enabled but executor is not configured");
                }
                sandboxDir = createSandboxCopy(repoDir.toPath());
                workDir = sandboxDir.toFile();
                log.info("[FixPipeline] Using Docker sandbox workspace {}", sandboxDir);
            }

            // Step 3: 应用代码变更
            log.info("[FixPipeline] Step 3: Applying {} code changes", proposal.getChanges().size());
            for (FixProposal.CodeChange change : proposal.getChanges()) {
                if (change.getFixedCode() != null && !change.getFixedCode().isEmpty()) {
                    applyChange(workDir, change);
                }
            }

            // Step 4: 编译/扩展操作验证（失败则中止，不允许推送）
            if (props.getBuild().isEnabled()) {
                result.setStatus("COMPILING");
                log.info("[FixPipeline] Step 4: Compiling{}", sandboxDir != null ? " in Docker sandbox" : "");
                String buildOutput = compile(workDir, sandboxDir != null);
                result.setBuildOutput(buildOutput);
            }

            // 沙箱内可能包含 Shell/任意文件修改；仅在成功后回写宿主机仓库
            if (sandboxDir != null) {
                log.info("[FixPipeline] Copying sandbox changes back to repository");
                copyBack(sandboxDir, repoDir.toPath());
            }

            // Step 5: 提交并推送
            result.setStatus("PUSHING");
            log.info("[FixPipeline] Step 5: Committing and pushing");
            String commitMessage = "[APM-AI] fix: " + proposal.getSummary();
            String commitId = gitService.commitAndPush(repoDir, commitMessage, fixBranch);
            result.setCommitId(commitId);
            result.setCommitMessage(commitMessage);

            // 完成
            result.setStatus("SUCCESS");
            result.setEndTime(System.currentTimeMillis());
            log.info("[FixPipeline] Fix complete: branch={}, commit={}", fixBranch, commitId);

        } catch (Exception e) {
            log.error("[FixPipeline] Fix failed: {}", e.getMessage(), e);
            result.setStatus("FAILED");
            result.setErrorMessage(e.getMessage());
            result.setEndTime(System.currentTimeMillis());
            if (repoDir != null) {
                try {
                    gitService.resetHard(repoDir);
                } catch (Exception cleanupError) {
                    log.warn("[FixPipeline] Failed to reset working tree after failure: {}", cleanupError.getMessage());
                }
            }
        } finally {
            if (sandboxDir != null) {
                deleteRecursively(sandboxDir);
            }
        }

        return result;
    }

    /**
     * 异步执行修复
     */
    public void executeAsync(String proposalId, FixProposal proposal, String repoUrl, String branch) {
        Thread t = new Thread(() -> execute(proposalId, proposal, repoUrl, branch), "fix-pipeline-" + proposalId);
        t.setDaemon(true);
        t.start();
    }

    /**
     * 获取修复结果
     */
    public FixResult getResult(String proposalId) {
        return results.get(proposalId);
    }

    // ---- 私有方法 ----

    /**
     * 应用单个代码变更：要求 originalCode 在目标文件中唯一匹配，然后替换为 fixedCode。
     * 任何路径越界、文件不存在、匹配失败或多次匹配都会中止流水线，绝不整文件覆盖。
     */
    private void applyChange(File repoDir, FixProposal.CodeChange change) throws IOException {
        String relativeFile = change.getFile();
        if (relativeFile == null || relativeFile.trim().isEmpty()) {
            throw new IllegalArgumentException("变更文件路径为空");
        }
        String cleaned = relativeFile.trim().replace('\\', '/');
        if (cleaned.startsWith("/") || cleaned.matches("^[A-Za-z]:.*")) {
            throw new IllegalArgumentException("拒绝绝对路径变更: " + relativeFile);
        }

        Path repoRoot = repoDir.toPath().toAbsolutePath().normalize();
        Path sourcePath = repoRoot.resolve(cleaned).normalize();
        if (!sourcePath.startsWith(repoRoot) || sourcePath.equals(repoRoot)) {
            throw new IllegalArgumentException("变更文件越出仓库目录: " + relativeFile);
        }
        Path gitDir = repoRoot.resolve(".git").normalize();
        if (sourcePath.startsWith(gitDir)) {
            throw new IllegalArgumentException("拒绝修改 .git 目录文件: " + relativeFile);
        }
        if (!Files.isRegularFile(sourcePath)) {
            throw new IOException("变更文件不存在: " + relativeFile);
        }
        // 解析真实路径，防止仓库内符号链接/联接点指向仓库外或 .git
        Path realRoot = repoRoot.toRealPath();
        Path realSource = sourcePath.toRealPath();
        Path realGitDir = repoRoot.resolve(".git").toAbsolutePath().normalize();
        if (!realSource.startsWith(realRoot) || realSource.startsWith(realGitDir)) {
            throw new IllegalArgumentException("变更文件真实路径越出仓库目录: " + relativeFile);
        }

        String content = new String(Files.readAllBytes(sourcePath), StandardCharsets.UTF_8);
        String original = change.getOriginalCode();
        String fixed = change.getFixedCode();
        if (original == null || original.isEmpty()) {
            throw new IllegalArgumentException("originalCode 为空，无法安全应用变更: " + relativeFile);
        }

        String candidateOriginal = original;
        if (!content.contains(candidateOriginal) && content.contains("\r\n")) {
            String crlfOriginal = original.replace("\r\n", "\n").replace("\n", "\r\n");
            if (content.contains(crlfOriginal)) {
                candidateOriginal = crlfOriginal;
            }
        }
        if (!content.contains(candidateOriginal) && !content.contains("\r\n")) {
            String lfOriginal = original.replace("\r\n", "\n");
            if (content.contains(lfOriginal)) {
                candidateOriginal = lfOriginal;
            }
        }

        int first = content.indexOf(candidateOriginal);
        if (first < 0) {
            throw new IllegalStateException("未在文件中找到 originalCode，拒绝覆盖整个文件: " + relativeFile);
        }
        int last = content.lastIndexOf(candidateOriginal);
        if (last != first) {
            throw new IllegalStateException("originalCode 在文件中出现多次，无法确定修复位置: " + relativeFile);
        }

        String replacement = fixed;
        if (content.contains("\r\n") && !replacement.contains("\r\n")) {
            replacement = replacement.replace("\r\n", "\n").replace("\n", "\r\n");
        }
        String updated = content.substring(0, first) + replacement + content.substring(first + candidateOriginal.length());
        Files.write(sourcePath, updated.getBytes(StandardCharsets.UTF_8));
        log.info("[FixPipeline] Applied change to {}", relativeFile);
    }

    /**
     * 执行编译；非 0 退出或超时都会抛出异常以中止修复和推送。
     */
    private String compile(File repoDir, boolean sandbox) throws IOException, InterruptedException {
        String command = props.getBuild().getCommand();
        if (command == null || command.trim().isEmpty()) {
            throw new IllegalStateException("编译命令为空");
        }
        long timeoutMs = props.getBuild().getTimeoutMs();
        if (sandbox) {
            if (sandboxExecutor == null || agentScopeProperties == null) {
                throw new IllegalStateException("Docker sandbox executor is not configured");
            }
            DockerSandboxExecutor.ExecutionResult result = sandboxExecutor.run(
                    repoDir.toPath(),
                    agentScopeProperties.getSandboxImage(),
                    command.trim(),
                    timeoutMs);
            if (!result.isSuccess()) {
                log.warn("[FixPipeline] Sandbox build failed with exit code {}: {}",
                        result.getExitCode(), result.getOutput());
                throw new IllegalStateException("Sandbox build failed with exit code "
                        + result.getExitCode() + "\n" + result.getOutput());
            }
            return "[OK] Sandbox build succeeded\n" + result.getOutput();
        }
        File outputFile = File.createTempFile("apm-fix-build-", ".log");
        try {
            ProcessBuilder pb = new ProcessBuilder(shellCommand(command.trim()));
            pb.directory(repoDir);
            pb.redirectErrorStream(true);
            pb.redirectOutput(outputFile);
            pb.environment().put("JAVA_HOME", System.getProperty("java.home"));

            Process process = pb.start();
            boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
                String output = readOutput(outputFile);
                throw new IllegalStateException("Build timed out after " + timeoutMs + "ms\n" + output);
            }

            String output = readOutput(outputFile);
            int exitCode = process.exitValue();
            if (exitCode != 0) {
                log.warn("[FixPipeline] Build failed with exit code {}: {}", exitCode, output);
                throw new IllegalStateException("Build failed with exit code " + exitCode + "\n" + output);
            }
            return "[OK] Build succeeded\n" + output;
        } finally {
            if (outputFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                outputFile.delete();
            }
        }
    }

    private boolean isDockerSandboxEnabled() {
        if (aiProperties == null || agentScopeProperties == null) {
            return false;
        }
        String stage = aiProperties.getAutonomy() == null ? null : aiProperties.getAutonomy().getStage();
        String sandbox = agentScopeProperties.getSandbox();
        return "autonomous".equalsIgnoreCase(stage) && "docker".equalsIgnoreCase(sandbox);
    }

    /**
     * 复制仓库到临时工作目录；排除 .git/target/node_modules 等，避免污染宿主仓库。
     */
    private Path createSandboxCopy(Path repoRoot) throws IOException {
        Path sourceRoot = repoRoot.toAbsolutePath().normalize();
        Path sandbox = Files.createTempDirectory("apm-fix-sandbox-");
        try (Stream<Path> stream = Files.walk(sourceRoot)) {
            stream.sorted().forEach(source -> {
                if (source.equals(sourceRoot)) {
                    return;
                }
                Path relative = sourceRoot.relativize(source);
                if (skipSandboxPath(relative)) {
                    return;
                }
                Path target = sandbox.resolve(relative);
                try {
                    if (Files.isDirectory(source)) {
                        Files.createDirectories(target);
                    } else if (Files.isRegularFile(source) && !Files.isSymbolicLink(source)) {
                        Files.createDirectories(target.getParent());
                        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING,
                                StandardCopyOption.COPY_ATTRIBUTES);
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        return sandbox;
    }

    /**
     * 仅在沙箱命令成功后，把沙箱内文件（含 Shell/任意文件修改）回写到宿主机仓库。
     */
    private void copyBack(Path sandbox, Path repoRoot) throws IOException {
        Path targetRoot = repoRoot.toAbsolutePath().normalize();
        try (Stream<Path> stream = Files.walk(sandbox)) {
            stream.sorted().forEach(source -> {
                if (source.equals(sandbox)) {
                    return;
                }
                Path relative = sandbox.relativize(source);
                if (skipSandboxPath(relative)) {
                    return;
                }
                Path target = targetRoot.resolve(relative);
                try {
                    if (Files.isDirectory(source)) {
                        Files.createDirectories(target);
                    } else if (Files.isRegularFile(source)) {
                        Files.createDirectories(target.getParent());
                        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING,
                                StandardCopyOption.COPY_ATTRIBUTES);
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private static boolean skipSandboxPath(Path relative) {
        for (Path segment : relative) {
            String name = segment.toString();
            if (".git".equals(name) || "target".equals(name)
                    || "node_modules".equals(name) || ".idea".equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static void deleteRecursively(Path directory) {
        if (directory == null || !Files.exists(directory)) {
            return;
        }
        try (Stream<Path> stream = Files.walk(directory)) {
            stream.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // best effort
                }
            });
        } catch (IOException ignored) {
            // best effort
        }
    }

    private static java.util.List<String> shellCommand(String command) {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("win")) {
            return java.util.List.of("cmd.exe", "/c", command);
        }
        return java.util.List.of("sh", "-lc", command);
    }

    private String readOutput(File outputFile) {
        try {
            String output = new String(Files.readAllBytes(outputFile.toPath()), StandardCharsets.UTF_8);
            if (output.length() > 20000) {
                return output.substring(0, 20000) + "\n...(truncated)";
            }
            return output;
        } catch (IOException e) {
            return "";
        }
    }
}
