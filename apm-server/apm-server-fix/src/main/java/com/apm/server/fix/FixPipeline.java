package com.apm.server.fix;

import com.apm.server.fix.dto.FixProposal;
import com.apm.server.fix.dto.FixResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 修复流水线 —— 编排完整修复流程：分支 → patch → 编译 → commit → push
 */
@org.springframework.stereotype.Service
@ConditionalOnProperty(prefix = "apm.fix", name = "enabled", havingValue = "true")
public class FixPipeline {

    private static final Logger log = LoggerFactory.getLogger(FixPipeline.class);

    private final GitService gitService;
    private final FixProperties props;

    /** 内存存储修复任务状态 */
    private final ConcurrentHashMap<String, FixResult> results = new ConcurrentHashMap<>();

    public FixPipeline(GitService gitService, FixProperties props) {
        this.gitService = gitService;
        this.props = props;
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

        try {
            // Step 1: 确保仓库就绪
            log.info("[FixPipeline] Step 1: Ensuring repository");
            File repoDir = gitService.ensureRepository(repoUrl, branch);

            // Step 2: 创建修复分支
            String fixBranch;
            if (props.getPush().isCreateBranch()) {
                fixBranch = props.getPush().getBranchPrefix() + "-" + proposalId.substring(0, 8);
                log.info("[FixPipeline] Step 2: Creating branch {}", fixBranch);
                gitService.createBranch(repoDir, fixBranch);
            } else {
                fixBranch = gitService.getCurrentBranch(repoDir);
            }
            result.setBranch(fixBranch);

            // Step 3: 应用代码变更
            log.info("[FixPipeline] Step 3: Applying {} code changes", proposal.getChanges().size());
            for (FixProposal.CodeChange change : proposal.getChanges()) {
                if (change.getFixedCode() != null && !change.getFixedCode().isEmpty()) {
                    applyChange(repoDir, change);
                }
            }

            // Step 4: 编译验证（可选）
            if (props.getBuild().isEnabled()) {
                result.setStatus("COMPILING");
                log.info("[FixPipeline] Step 4: Compiling");
                String buildOutput = compile(repoDir);
                result.setBuildOutput(buildOutput);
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
     * 应用单个代码变更：在文件中找到 originalCode 替换为 fixedCode
     */
    private void applyChange(File repoDir, FixProposal.CodeChange change) throws IOException {
        File sourceFile = repoDir.toPath().resolve(change.getFile()).toFile();
        if (!sourceFile.exists()) {
            log.warn("[FixPipeline] File not found: {}", change.getFile());
            return;
        }

        String content = new String(Files.readAllBytes(sourceFile.toPath()), StandardCharsets.UTF_8);
        String original = change.getOriginalCode();
        String fixed = change.getFixedCode();

        if (original != null && !original.isEmpty() && content.contains(original)) {
            content = content.replaceFirst(Pattern.quote(original), Matcher.quoteReplacement(fixed));
            Files.write(sourceFile.toPath(), content.getBytes(StandardCharsets.UTF_8));
            log.info("[FixPipeline] Applied change to {}", change.getFile());
        } else {
            log.warn("[FixPipeline] Original code not found in {}, writing fixed code as full content", change.getFile());
            Files.write(sourceFile.toPath(), fixed.getBytes(StandardCharsets.UTF_8));
        }
    }

    /**
     * 执行编译
     */
    private String compile(File repoDir) throws IOException, InterruptedException {
        String command = props.getBuild().getCommand();
        ProcessBuilder pb = new ProcessBuilder(command.split("\\s+"));
        pb.directory(repoDir);
        pb.redirectErrorStream(true);
        pb.environment().put("JAVA_HOME", System.getProperty("java.home"));

        Process process = pb.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        boolean success = process.waitFor(props.getBuild().getTimeoutMs(), java.util.concurrent.TimeUnit.MILLISECONDS);

        if (!success) {
            process.destroyForcibly();
            throw new RuntimeException("Build timed out after " + props.getBuild().getTimeoutMs() + "ms");
        }

        int exitCode = process.exitValue();
        if (exitCode != 0) {
            log.warn("[FixPipeline] Build failed with exit code {}: {}", exitCode, output);
            return "[WARN] Build exit code=" + exitCode + "\n" + output;
        }

        return "[OK] Build succeeded\n" + output;
    }
}
