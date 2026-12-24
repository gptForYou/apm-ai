package com.apm.server.agentscope;

import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * 共享 HarnessAgent 装配模板。
 *
 * <p>Phase 1 固定为只读/单轮分析场景：显式关闭 filesystem/shell/web/memory/compaction/
 * transcript/workspace context/at-path/subagents/tools.json/skills/plan mode 等能力，
 * 仅保留调用方注册的只读工具。状态存储与沙箱仅作为后端选择，不改变工具权限。</p>
 */
public class AgentScopeHarnessFactory {

    private static final Logger log = LoggerFactory.getLogger(AgentScopeHarnessFactory.class);

    private final String engine;

    public AgentScopeHarnessFactory(String engine) {
        this.engine = engine;
    }

    /** 仅 apm.ai.engine=agentscope 时启用；非法值按 legacy 处理。 */
    public boolean isEngineEnabled() {
        return "agentscope".equals(normalizeEngine(engine));
    }

    public String normalizeEngine(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if ("agentscope".equals(value) || "legacy".equals(value)) {
            return value;
        }
        if (!value.isEmpty()) {
            log.warn("[AgentScope] Invalid apm.ai.engine '{}', falling back to legacy", value);
        }
        return "legacy";
    }

    /**
     * 构建只读 HarnessAgent。调用方负责每次请求新建并 close()。
     */
    public HarnessAgent create(HarnessAgentSpec spec) {
        if (!isEngineEnabled()) {
            throw new AgentScopeException("AgentScope engine is not enabled (apm.ai.engine != agentscope)");
        }
        if (spec == null) {
            throw new AgentScopeException("harness agent spec must not be null");
        }
        if (spec.getModel() == null) {
            throw new AgentScopeException("harness agent model must not be null");
        }
        if (spec.getSysPrompt() == null || spec.getSysPrompt().trim().isEmpty()) {
            throw new AgentScopeException("harness agent sysPrompt must not be blank");
        }
        Toolkit toolkit = spec.getToolkit() == null ? new Toolkit() : spec.getToolkit();
        Path workspace = spec.getWorkspace();
        if (workspace == null) {
            workspace = defaultWorkspace();
        }
        try {
            Files.createDirectories(workspace);
        } catch (Exception e) {
            throw new AgentScopeException("failed to prepare harness workspace: " + safeMessage(e), e);
        }

        HarnessAgent.Builder builder = HarnessAgent.builder()
                .name(spec.getName())
                .description(spec.getDescription())
                .sysPrompt(spec.getSysPrompt())
                .model(spec.getModel())
                .toolkit(toolkit)
                .maxIters(Math.max(1, spec.getMaxIters()))
                .workspace(workspace)
                // Phase 1 只读/无副作用关闭项
                .disableFilesystemTools()
                .disableShellTool()
                .disableWebTools()
                .disableMemoryTools()
                .disableMemoryHooks()
                .disableCompaction()
                .disableToolResultEviction()
                .disableTranscript()
                .disableWorkspaceContext()
                .disableAtPathExpansion()
                .disableSubagents()
                .disableDynamicSubagents()
                .disableToolsConfig()
                .disableDefaultWorkspaceSkills()
                .disableDynamicSkills()
                .skillsEnabled(false)
                .enablePlanMode(false)
                .enableAgentTracingLog(false)
                // 2.0 起为 no-op，保留以表达“不跨请求持久化会话”的意图
                .disableSessionPersistence();

        if (spec.getGenerateOptions() != null) {
            builder.generateOptions(spec.getGenerateOptions());
        }
        if (spec.getModelExecutionConfig() != null) {
            builder.modelExecutionConfig(spec.getModelExecutionConfig());
        }
        if (spec.getToolExecutionConfig() != null) {
            builder.toolExecutionConfig(spec.getToolExecutionConfig());
        }
        if (spec.getStateStore() != null) {
            builder.stateStore(spec.getStateStore());
        }
        if (spec.getSandboxSpec() != null) {
            builder.filesystem(spec.getSandboxSpec());
        }
        HarnessAgent agent = builder.build();
        // Harness 在 messageBus 非空时会自动注册 wait_async_results；Phase 1 只允许
        // 调用方注册的只读工具，因此在构建后显式移除该隐藏工具。
        Toolkit runtimeToolkit = agent.getToolkit();
        if (runtimeToolkit != null) {
            runtimeToolkit.removeTool("wait_async_results");
            log.info("[AgentScope] Harness toolkit tools={}", runtimeToolkit.getToolNames());
        }
        return agent;
    }

    /**
     * 非敏感的临时占位 workspace，不落到 ${user.dir}/.agentscope/workspace。
     */
    public Path defaultWorkspace() {
        return Path.of(System.getProperty("java.io.tmpdir", "."), "apm-agentscope", "workspace");
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        if (message == null) {
            return error.getClass().getSimpleName();
        }
        return message.length() > 300 ? message.substring(0, 300) : message;
    }
}
