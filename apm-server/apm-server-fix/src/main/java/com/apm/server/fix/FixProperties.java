package com.apm.server.fix;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * AI Fix 模块配置
 * apm.fix.*
 */
@Component
@ConfigurationProperties(prefix = "apm.fix")
@ConditionalOnProperty(prefix = "apm.fix", name = "enabled", havingValue = "true", matchIfMissing = false)
public class FixProperties {

    private boolean enabled = false;
    private Git git = new Git();
    private Build build = new Build();
    private Push push = new Push();
    private Agent agent = new Agent();

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public Git getGit() { return git; }
    public void setGit(Git git) { this.git = git; }
    public Build getBuild() { return build; }
    public void setBuild(Build build) { this.build = build; }
    public Push getPush() { return push; }
    public void setPush(Push push) { this.push = push; }
    public Agent getAgent() { return agent; }
    public void setAgent(Agent agent) { this.agent = agent; }

    public static class Git {
        private String repoUrl = "";
        private String cacheDir = "./git-cache";
        private String defaultBranch = "main";
        private String token = "";
        private long cloneTimeoutMs = 60000;
        private long pullTimeoutMs = 30000;

        public String getRepoUrl() { return repoUrl; }
        public void setRepoUrl(String repoUrl) { this.repoUrl = repoUrl; }
        public String getCacheDir() { return cacheDir; }
        public void setCacheDir(String cacheDir) { this.cacheDir = cacheDir; }
        public String getDefaultBranch() { return defaultBranch; }
        public void setDefaultBranch(String defaultBranch) { this.defaultBranch = defaultBranch; }
        public String getToken() { return token; }
        public void setToken(String token) { this.token = token; }
        public long getCloneTimeoutMs() { return cloneTimeoutMs; }
        public void setCloneTimeoutMs(long cloneTimeoutMs) { this.cloneTimeoutMs = cloneTimeoutMs; }
        public long getPullTimeoutMs() { return pullTimeoutMs; }
        public void setPullTimeoutMs(long pullTimeoutMs) { this.pullTimeoutMs = pullTimeoutMs; }
    }

    public static class Build {
        private boolean enabled = true;
        private String command = "mvn compile -q -DskipTests";
        private long timeoutMs = 120000;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getCommand() { return command; }
        public void setCommand(String command) { this.command = command; }
        public long getTimeoutMs() { return timeoutMs; }
        public void setTimeoutMs(long timeoutMs) { this.timeoutMs = timeoutMs; }
    }

    public static class Push {
        private boolean autoPush = true;
        private boolean createBranch = true;
        private String branchPrefix = "fix/apm-ai";

        public boolean isAutoPush() { return autoPush; }
        public void setAutoPush(boolean autoPush) { this.autoPush = autoPush; }
        public boolean isCreateBranch() { return createBranch; }
        public void setCreateBranch(boolean createBranch) { this.createBranch = createBranch; }
        public String getBranchPrefix() { return branchPrefix; }
        public void setBranchPrefix(String branchPrefix) { this.branchPrefix = branchPrefix; }
    }

    public static class Agent {
        private int maxTokens = 4096;
        private double temperature = 0.1;

        public int getMaxTokens() { return maxTokens; }
        public void setMaxTokens(int maxTokens) { this.maxTokens = maxTokens; }
        public double getTemperature() { return temperature; }
        public void setTemperature(double temperature) { this.temperature = temperature; }
    }
}
