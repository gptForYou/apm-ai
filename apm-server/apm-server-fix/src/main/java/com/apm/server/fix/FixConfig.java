package com.apm.server.fix;

import com.apm.server.agentscope.AgentScopeProperties;
import com.apm.server.agentscope.DockerSandboxExecutor;
import com.apm.server.ai.AiProperties;
import com.apm.server.ai.AiTokenUsageService;
import com.apm.server.ai.LlmClient;
import com.apm.server.storage.spi.LogStorage;
import com.apm.server.storage.spi.TraceStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * AI Fix 模块 Spring 配置
 * 仅在 apm.fix.enabled=true 时激活
 */
@Configuration
@ConditionalOnProperty(prefix = "apm.fix", name = "enabled", havingValue = "true")
public class FixConfig {

    private static final Logger log = LoggerFactory.getLogger(FixConfig.class);

    @Bean
    public GitService gitService(FixProperties props) {
        log.info("[Fix] Initializing GitService: cacheDir={}", props.getGit().getCacheDir());
        return new GitService(props);
    }

    @Bean
    public CodeAgentService codeAgentService(LlmClient llmClient, FixProperties props,
                                             AiTokenUsageService tokenUsageService) {
        log.info("[Fix] Initializing CodeAgentService");
        return new CodeAgentService(llmClient, props, tokenUsageService);
    }

    @Bean
    public FixPipeline fixPipeline(GitService gitService, FixProperties props,
                                   ObjectProvider<AiProperties> aiProperties,
                                   ObjectProvider<AgentScopeProperties> agentScopeProperties,
                                   ObjectProvider<DockerSandboxExecutor> sandboxExecutor) {
        log.info("[Fix] Initializing FixPipeline (docker sandbox available={})",
                sandboxExecutor.getIfAvailable() != null);
        return new FixPipeline(gitService, props,
                aiProperties.getIfAvailable(),
                agentScopeProperties.getIfAvailable(),
                sandboxExecutor.getIfAvailable());
    }
}
