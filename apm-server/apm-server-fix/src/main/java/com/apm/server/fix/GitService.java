package com.apm.server.fix;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Git 操作服务 —— 使用 ProcessBuilder 参数数组直接调用 git（不经过 shell），
 * 通过 http.extraHeader 传递 Base64 认证头，避免 token 进入 URL 或日志。
 */
public class GitService {

    private static final Logger log = LoggerFactory.getLogger(GitService.class);

    private final FixProperties props;

    public GitService(FixProperties props) {
        this.props = props;
    }

    /**
     * 获取仓库本地目录，如果不存在则克隆
     */
    public File ensureRepository(String repoUrl, String branch) throws Exception {
        if (branch == null || branch.trim().isEmpty()) {
            branch = "main";
        }
        File repoDir = getRepoDir(repoUrl);
        if (isGitRepo(repoDir)) {
            pull(repoDir, branch);
            return repoDir;
        }
        return cloneRepository(repoUrl, branch, repoDir);
    }

    /**
     * 克隆仓库
     */
    public File cloneRepository(String repoUrl, String branch, File targetDir) throws Exception {
        log.info("[Git] Cloning {} branch={} to {}", repoUrl, branch, targetDir.getAbsolutePath());
        Files.createDirectories(targetDir.toPath().getParent());

        List<String> cmd = gitCommand("clone", "--depth", "1");
        if (branch != null && !branch.isEmpty()) {
            cmd.add("-b");
            cmd.add(branch);
        }
        cmd.add(repoUrl);
        cmd.add(targetDir.getAbsolutePath());

        exec(cmd, targetDir.getParentFile(), props.getGit().getCloneTimeoutMs());
        log.info("[Git] Clone complete: {}", targetDir.getAbsolutePath());
        return targetDir;
    }

    /**
     * 拉取最新代码：强制回到指定基础分支并清理上次失败遗留的工作区与临时分支状态。
     */
    public void pull(File repoDir, String branch) throws Exception {
        validateBranchName(branch);
        log.info("[Git] Syncing {} to origin/{}", repoDir.getAbsolutePath(), branch);
        exec(gitCommand("fetch", "origin"), repoDir, props.getGit().getPullTimeoutMs());
        exec(gitCommand("checkout", "-B", branch, "origin/" + branch), repoDir, 60000);
        exec(gitCommand("reset", "--hard", "origin/" + branch), repoDir, 60000);
        exec(gitCommand("clean", "-fd"), repoDir, 60000);
        log.info("[Git] Sync complete: {}", branch);
    }

    /**
     * 创建并切换到新分支
     */
    public void createBranch(File repoDir, String branchName) throws Exception {
        validateBranchName(branchName);
        log.info("[Git] Creating branch: {} in {}", branchName, repoDir.getAbsolutePath());
        exec(gitCommand("checkout", "-B", branchName), repoDir, 60000);
        log.info("[Git] Switched to branch: {}", branchName);
    }

    /**
     * 切换分支
     */
    public void checkout(File repoDir, String branchName) throws Exception {
        validateBranchName(branchName);
        log.info("[Git] Checking out branch: {} in {}", branchName, repoDir.getAbsolutePath());
        exec(gitCommand("checkout", branchName), repoDir, 60000);
    }

    /**
     * 获取当前分支名
     */
    public String getCurrentBranch(File repoDir) throws Exception {
        String result = exec(gitCommand("rev-parse", "--abbrev-ref", "HEAD"), repoDir, 60000);
        return result.trim();
    }

    /**
     * 修改文件内容
     */
    public void modifyFile(File repoDir, String relativePath, String content) throws IOException {
        Path root = repoDir.toPath().toAbsolutePath().normalize();
        Path filePath = root.resolve(relativePath).normalize();
        if (!filePath.startsWith(root) || filePath.startsWith(root.resolve(".git"))) {
            throw new IllegalArgumentException("非法文件路径: " + relativePath);
        }
        Files.createDirectories(filePath.getParent());
        Files.write(filePath, content.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 添加、提交并推送
     */
    public String commitAndPush(File repoDir, String message, String branch) throws Exception {
        validateBranchName(branch);
        log.info("[Git] Committing and pushing: {}", message);
        exec(gitCommand("add", "-A"), repoDir, 60000);
        exec(gitCommand("commit", "-m", message), repoDir, 60000);
        String commitId = exec(gitCommand("rev-parse", "HEAD"), repoDir, 60000).trim();
        log.info("[Git] Committed: {}", commitId);

        exec(gitCommand("push", "origin", branch), repoDir, 60000);
        log.info("[Git] Pushed to origin/{}", branch);

        return commitId;
    }

    /**
     * 获取仓库状态（是否有未提交的变更）
     */
    public boolean hasChanges(File repoDir) throws Exception {
        String result = exec(gitCommand("status", "--porcelain"), repoDir, 60000);
        return !result.trim().isEmpty();
    }

    /**
     * 丢弃所有本地变更
     */
    public void resetHard(File repoDir) throws Exception {
        exec(gitCommand("reset", "--hard"), repoDir, 60000);
    }

    // ---- 私有方法 ----

    private File getRepoDir(String repoUrl) {
        String repoName = repoUrl.replaceAll(".*[/\\\\]", "").replaceAll("\\.git$", "");
        return Paths.get(props.getGit().getCacheDir(), repoName).toFile();
    }

    private boolean isGitRepo(File dir) {
        return new File(dir, ".git").isDirectory();
    }

    /**
     * 组装 git 命令参数；认证令牌通过 -c http.extraHeader 传递（Base64 编码），
     * 不进入 URL、不经过 shell，也不写入日志。
     */
    private List<String> gitCommand(String... args) {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        String token = props.getGit().getToken();
        if (token != null && !token.isEmpty()) {
            cmd.add("-c");
            cmd.add("http.extraHeader=" + buildAuthHeader(token));
        }
        cmd.addAll(Arrays.asList(args));
        return cmd;
    }

    private String buildAuthHeader(String token) {
        String credential = token + ":";
        String encoded = Base64.getEncoder().encodeToString(credential.getBytes(StandardCharsets.UTF_8));
        return "Authorization: Basic " + encoded;
    }

    private void validateBranchName(String branchName) {
        if (branchName == null || branchName.trim().isEmpty()) {
            throw new IllegalArgumentException("分支名不能为空");
        }
        String name = branchName.trim();
        if (name.startsWith("-") || name.contains("..") || name.contains(" ")) {
            throw new IllegalArgumentException("非法分支名: " + branchName);
        }
    }

    /**
     * 执行 git 命令（参数数组，不经过 shell）。
     */
    private String exec(List<String> cmd, File workDir, long timeoutMs) throws Exception {
        if (workDir == null) {
            workDir = new File(".");
        }
        String display = sanitizeForLog(cmd);
        log.debug("[Git] Exec: {} in {}", display, workDir.getAbsolutePath());

        File outputFile = File.createTempFile("apm-git-", ".log");
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.directory(workDir);
            pb.redirectErrorStream(true);
            pb.redirectOutput(outputFile);
            pb.environment().put("GIT_TERMINAL_PROMPT", "0");

            Process process = pb.start();
            boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
                String output = readOutput(outputFile);
                throw new RuntimeException("Git command timed out after " + timeoutMs + "ms: " + display + "\n" + output);
            }
            String output = readOutput(outputFile);
            int exitCode = process.exitValue();
            if (exitCode != 0) {
                throw new RuntimeException("Git command failed (exit=" + exitCode + "): " + display + "\n" + output);
            }
            return output;
        } finally {
            if (outputFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                outputFile.delete();
            }
        }
    }

    private String sanitizeForLog(List<String> cmd) {
        StringBuilder sb = new StringBuilder();
        for (String arg : cmd) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            if (arg.startsWith("http.extraHeader=")) {
                sb.append("http.extraHeader=****");
            } else {
                sb.append(arg);
            }
        }
        return sb.toString();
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
