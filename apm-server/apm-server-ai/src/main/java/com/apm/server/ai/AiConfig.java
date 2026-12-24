package com.apm.server.ai;

import com.apm.server.ai.agent.AnalysisAgent;
import com.apm.server.storage.spi.JvmMetricStorage;
import com.apm.server.storage.spi.LogStorage;
import com.apm.server.storage.spi.TraceStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/**
 * AI module Spring configuration.
 * Only activates when apm.ai.enabled=true.
 */
@AutoConfiguration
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
    public LogAnalyzer logAnalyzer(LogStorage logStorage, LlmClient llmClient,
                                    AiProperties props, AiResultCache cache,
                                    AnalysisAgent analysisAgent, AiTokenUsageService tokenUsageService) {
        log.info("[AI] Initializing LogAnalyzer (maxLogsPerRequest={}, windowMs={}, agentEnabled={})",
                props.getAnalysis().getMaxLogsPerRequest(), props.getAnalysis().getWindowMs(),
                props.getAnalysis().getAgent().isEnabled());
        return new LogAnalyzer(logStorage, llmClient, props, cache, analysisAgent, tokenUsageService);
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
