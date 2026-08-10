package com.apm.agent.plugin;

import com.apm.agent.config.AgentConfig;
import com.apm.agent.reporter.GRPCReporter;
import net.bytebuddy.agent.builder.AgentBuilder;

/**
 * 插件 SPI 接口 —— 每个 Agent 插件实现此接口
 * <p>
 * 插件通过 META-INF/services/com.apm.agent.plugin.ApmPlugin 自动发现。
 */
public interface ApmPlugin {

    /**
     * 插件名称（用于配置禁用）
     */
    String name();

    /**
     * 定义字节码增强规则
     *
     * @param agentBuilder ByteBuddy AgentBuilder
     * @param config       Agent 配置
     * @param reporter     上报器
     * @return 增强后的 AgentBuilder
     */
    AgentBuilder defineTransform(AgentBuilder agentBuilder, AgentConfig config, GRPCReporter reporter);
}
