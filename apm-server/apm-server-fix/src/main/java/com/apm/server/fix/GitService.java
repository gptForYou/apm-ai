package com.apm.server.fix;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.TimeUnit;

/**
 * Git 操作服务 —— 通过 ProcessBuilder 调用系统 git 命令实现仓库操作
 */
@org.springframework.stereotype.Service
@ConditionalOnProperty(prefix = "apm.fix", name = "enabled", havingValue = "true")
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
        File repoDir = getRepoDir(repoUrl);
        if (isGitRepo(repoDir)) {
            pull(repoDir);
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

        String authUrl = injectToken(repoUrl);
        StringBuilder cmd = new StringBuilder("git clone --depth 1");
        if (branch != null && !branch.isEmpty()) {
            cmd.append(" -b ").append(branch);
        }
        cmd.append(" ").append(authUrl).append(" ").append(targetDir.getAbsolutePath());

        exec(cmd.toString(), targetDir.getParentFile());
        log.info("[Git] Clone complete: {}", targetDir.getAbsolutePath());
        return targetDir;
    }

    /**
     * 拉取最新代码
     */
    public void pull(File repoDir) throws Exception {
        log.info("[Git] Pulling in {}", repoDir.getAbsolutePath());
        exec("git pull --ff-only", repoDir);
        log.info("[Git] Pull complete");
    }

    /**
     * 创建并切换到新分支
     */
    public void createBranch(File repoDir, String branchName) throws Exception {
        log.info("[Git] Creating branch: {} in {}", branchName, repoDir.getAbsolutePath());
        exec("git checkout -b " + branchName, repoDir);
        log.info("[Git] Switched to branch: {}", branchName);
    }

    /**
     * 切换分支
     */
    public void checkout(File repoDir, String branchName) throws Exception {
        log.info("[Git] Checking out branch: {} in {}", branchName, repoDir.getAbsolutePath());
        exec("git checkout " + branchName, repoDir);
    }

    /**
     * 获取当前分支名
     */
    public String getCurrentBranch(File repoDir) throws Exception {
        String result = exec("git rev-parse --abbrev-ref HEAD", repoDir);
        return result.trim();
    }

    /**
     * 修改文件内容
     */
    public void modifyFile(File repoDir, String relativePath, String content) throws IOException {
        Path filePath = repoDir.toPath().resolve(relativePath);
        Files.createDirectories(filePath.getParent());
        Files.writeString(filePath, content);
    }

    /**
     * 添加、提交并推送
     */
    public String commitAndPush(File repoDir, String message, String branch) throws Exception {
        log.info("[Git] Committing and pushing: {}", message);
        exec("git add -A", repoDir);
        exec("git commit -m \"" + message.replace("\"", "\\\"") + "\"", repoDir);
        String commitId = exec("git rev-parse HEAD", repoDir).trim();
        log.info("[Git] Committed: {}", commitId);

        // push 使用 token 认证：设置 extraHeader 注入 Authorization
        String token = props.getGit().getToken();
        if (token != null && !token.isEmpty()) {
            exec("git -c http.extraHeader=\"Authorization: Basic " + token + "\" push origin " + branch, repoDir);
        } else {
            exec("git push origin " + branch, repoDir);
        }
        log.info("[Git] Pushed to origin/{}", branch);

        return commitId;
    }

    /**
     * 获取仓库状态（是否有未提交的变更）
     */
    public boolean hasChanges(File repoDir) throws Exception {
        String result = exec("git status --porcelain", repoDir);
        return !result.trim().isEmpty();
    }

    /**
     * 丢弃所有本地变更
     */
    public void resetHard(File repoDir) throws Exception {
        exec("git reset --hard", repoDir);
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
     * 在仓库 URL 中注入 token 认证信息
     * https://gitee.com/user/repo.git → https://token@gitee.com/user/repo.git
     */
    private String injectToken(String repoUrl) {
        String token = props.getGit().getToken();
        if (token == null || token.isEmpty()) {
            return repoUrl;
        }
        // 替换 https:// 为 https://token@
        return repoUrl.replaceFirst("https://", "https://" + token + "@");
    }

    /**
     * 执行 shell 命令
     */
    private String exec(String command, File workDir) throws Exception {
        log.debug("[Git] Exec: {} in {}", command, workDir.getAbsolutePath());
        ProcessBuilder pb = new ProcessBuilder("bash", "-c", command);
        pb.directory(workDir);
        pb.redirectErrorStream(true);
        // 设置环境变量确保 git 使用 HTTPS
        pb.environment().put("GIT_TERMINAL_PROMPT", "0");

        Process process = pb.start();
        String output = new String(process.getInputStream().readAllBytes());
        boolean finished = process.waitFor(60, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            throw new RuntimeException("Git command timed out: " + command);
        }
        int exitCode = process.exitValue();
        if (exitCode != 0) {
            throw new RuntimeException("Git command failed (exit=" + exitCode + "): " + output);
        }
        return output;
    }
}
