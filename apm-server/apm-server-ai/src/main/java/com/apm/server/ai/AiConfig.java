package com.apm.server.ai;

import com.apm.server.agentscope.AgentScopeAutoConfiguration;
import com.apm.server.agentscope.AgentScopeHarnessFactory;
import com.apm.server.agentscope.AgentScopeModelFactory;
import com.apm.server.agentscope.AgentScopeProperties;
import com.apm.server.agentscope.AgentScopeSandboxFactory;
import com.apm.server.agentscope.AgentScopeStateStoreFactory;
import com.apm.server.ai.agent.AnalysisAgent;
import com.apm.server.ai.agentscope.AgentScopeAnalysisEngine;
import com.apm.server.storage.spi.JvmMetricStorage;
import com.apm.server.storage.spi.LogStorage;
import com.apm.server.storage.spi.TraceStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/**
 * AI module Spring configuration.
 * Only activates when apm.ai.enabled=true.
 */
@AutoConfiguration
@AutoConfigureAfter(AgentScopeAutoConfiguration.class)
@ConditionalOnProperty(prefix = "apm.ai", name = "enabled", havingValue = "true")
public class AiConfig {

    private static final Logger log = LoggerFactory.getLogger(AiConfig.class);

    @Bean
    public LlmClient llmClient(AiProperties props) {
        log.info("[AI] Initializing LLM client: endpoint={} model={}",
                props.getLlm().getEndpoint(), props.getLlm().getModel());
        return new LlmClient(props.getLlm());
    }

    @Bean
    public AiResultCache aiResultCache(AiProperties props) {
        return new AiResultCache(props.getCache().getMaxEntries(), props.getCache().getTtlMinutes());
    }

    @Bean
    public AiTokenUsageService aiTokenUsageService(AiResultCache cache) {
        return new AiTokenUsageService(cache);
    }

    @Bean
    public AnalysisAgent analysisAgent(LlmClient llmClient, AiProperties props,
                                       LogStorage logStorage, TraceStorage traceStorage,
                                       JvmMetricStorage metricStorage) {
        AiProperties.Agent agent = props.getAnalysis().getAgent();
        log.info("[AI] Initializing AnalysisAgent (enabled={}, maxSteps={}, maxToolCallsPerStep={})",
                agent.isEnabled(), agent.getMaxSteps(), agent.getMaxToolCallsPerStep());
        return new AnalysisAgent(llmClient, props, logStorage, traceStorage, metricStorage);
    }

    @Bean
    public LogAnalyzer logAnalyzer(LogStorage logStorage,
                                    AiProperties props, AiResultCache cache,
                                    RoutingAnalysisEngine analysisEngine,
                                    AiTokenUsageService tokenUsageService) {
        log.info("[AI] Initializing LogAnalyzer (maxLogsPerRequest={}, windowMs={}, agentEnabled={}, engine={})",
                props.getAnalysis().getMaxLogsPerRequest(), props.getAnalysis().getWindowMs(),
                props.getAnalysis().getAgent().isEnabled(), RoutingAnalysisEngine.normalizeEngine(props.getEngine()));
        return new LogAnalyzer(logStorage, props, cache, analysisEngine, tokenUsageService);
    }

    @Bean
    public LegacyAnalysisEngine legacyAnalysisEngine(LlmClient llmClient, AiProperties props,
                                                     AnalysisAgent analysisAgent) {
        return new LegacyAnalysisEngine(llmClient, props, analysisAgent);
    }

    @Bean
    public AgentScopeAnalysisEngine agentScopeAnalysisEngine(AiProperties props,
                                                             AgentScopeProperties agentScopeProperties,
                                                             LogStorage logStorage,
                                                             TraceStorage traceStorage,
                                                             JvmMetricStorage metricStorage,
                                                             AgentScopeHarnessFactory harnessFactory,
                                                             AgentScopeModelFactory modelFactory,
                                                             AgentScopeStateStoreFactory stateStoreFactory,
                                                             AgentScopeSandboxFactory sandboxFactory) {
        return new AgentScopeAnalysisEngine(props, agentScopeProperties, logStorage, traceStorage,
                metricStorage, harnessFactory, modelFactory, stateStoreFactory, sandboxFactory);
    }

    @Bean
    public RoutingAnalysisEngine routingAnalysisEngine(AiProperties props,
                                                       LegacyAnalysisEngine legacyAnalysisEngine,
                                                       AgentScopeAnalysisEngine agentScopeAnalysisEngine) {
        return new RoutingAnalysisEngine(props, legacyAnalysisEngine, agentScopeAnalysisEngine);
    }

    @Bean
    public ConversationQueryEngine conversationQueryEngine(TraceStorage traceStorage, LogStorage logStorage,
                                                            LlmClient llmClient, AiProperties props,
                                                            AiResultCache cache,
                                                            AiTokenUsageService tokenUsageService) {
        log.info("[AI] Initializing ConversationQueryEngine");
        return new ConversationQueryEngine(traceStorage, logStorage, llmClient, props, cache, tokenUsageService);
    }
}
