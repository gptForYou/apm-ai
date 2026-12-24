package com.apm.server.agentscope;

import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.filesystem.spec.SandboxFilesystemSpec;

import java.nio.file.Path;

/**
 * HarnessAgent 装配参数。共享模块只负责通用装配，具体系统提示、工具与模型由调用方提供。
 */
public class HarnessAgentSpec {

    private String name = "apm-harness-agent";
    private String description = "APM read-only harness agent";
    private String sysPrompt = "";
    private Model model;
    private Toolkit toolkit = new Toolkit();
    private int maxIters = 4;
    private GenerateOptions generateOptions;
    private ExecutionConfig modelExecutionConfig;
    private ExecutionConfig toolExecutionConfig;
    private AgentStateStore stateStore;
    private SandboxFilesystemSpec sandboxSpec;
    private Path workspace;

    public String getName() {
        return name;
    }

    public HarnessAgentSpec name(String name) {
        this.name = name;
        return this;
    }

    public String getDescription() {
        return description;
    }

    public HarnessAgentSpec description(String description) {
        this.description = description;
        return this;
    }

    public String getSysPrompt() {
        return sysPrompt;
    }

    public HarnessAgentSpec sysPrompt(String sysPrompt) {
        this.sysPrompt = sysPrompt;
        return this;
    }

    public Model getModel() {
        return model;
    }

    public HarnessAgentSpec model(Model model) {
        this.model = model;
        return this;
    }

    public Toolkit getToolkit() {
        return toolkit;
    }

    public HarnessAgentSpec toolkit(Toolkit toolkit) {
        this.toolkit = toolkit;
        return this;
    }

    public int getMaxIters() {
        return maxIters;
    }

    public HarnessAgentSpec maxIters(int maxIters) {
        this.maxIters = maxIters;
        return this;
    }

    public GenerateOptions getGenerateOptions() {
        return generateOptions;
    }

    public HarnessAgentSpec generateOptions(GenerateOptions generateOptions) {
        this.generateOptions = generateOptions;
        return this;
    }

    public ExecutionConfig getModelExecutionConfig() {
        return modelExecutionConfig;
    }

    public HarnessAgentSpec modelExecutionConfig(ExecutionConfig modelExecutionConfig) {
        this.modelExecutionConfig = modelExecutionConfig;
        return this;
    }

    public ExecutionConfig getToolExecutionConfig() {
        return toolExecutionConfig;
    }

    public HarnessAgentSpec toolExecutionConfig(ExecutionConfig toolExecutionConfig) {
        this.toolExecutionConfig = toolExecutionConfig;
        return this;
    }

    public AgentStateStore getStateStore() {
        return stateStore;
    }

    public HarnessAgentSpec stateStore(AgentStateStore stateStore) {
        this.stateStore = stateStore;
        return this;
    }

    public SandboxFilesystemSpec getSandboxSpec() {
        return sandboxSpec;
    }

    public HarnessAgentSpec sandboxSpec(SandboxFilesystemSpec sandboxSpec) {
        this.sandboxSpec = sandboxSpec;
        return this;
    }

    public Path getWorkspace() {
        return workspace;
    }

    public HarnessAgentSpec workspace(Path workspace) {
        this.workspace = workspace;
        return this;
    }
}
