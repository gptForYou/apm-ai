package com.apm.server.agentscope;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 共享 Harness 模块自动配置。
 *
 * <p>不依赖 apm-server-core / apm-server-ai / apm-server-fix；仅当 apm.ai.enabled=true 时注册
 * 通用工厂 Bean。legacy 引擎下这些工厂不会初始化模型/状态存储/沙箱/Harness。</p>
 */
@AutoConfiguration
@ConditionalOnProperty(prefix = "apm.ai", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(AgentScopeProperties.class)
public class AgentScopeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AgentScopeModelFactory agentScopeModelFactory() {
        return new AgentScopeModelFactory();
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentScopeStateStoreFactory agentScopeStateStoreFactory(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        return new AgentScopeStateStoreFactory(redisTemplateProvider);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentScopeSandboxFactory agentScopeSandboxFactory() {
        return new AgentScopeSandboxFactory();
    }

    @Bean
    @ConditionalOnMissingBean
    public DockerSandboxExecutor dockerSandboxExecutor(AgentScopeSandboxFactory sandboxFactory) {
        return new DockerSandboxExecutor(sandboxFactory);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentScopeHarnessFactory agentScopeHarnessFactory(
            @Value("${apm.ai.engine:legacy}") String engine) {
        return new AgentScopeHarnessFactory(engine);
    }
}
