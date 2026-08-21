package com.apm.server.ai;

import com.apm.server.storage.spi.LogStorage;
import com.apm.server.storage.spi.TraceStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * AI module Spring configuration.
 * Only activates when apm.ai.enabled=true.
 */
@Configuration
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
    public LogAnalyzer logAnalyzer(LogStorage logStorage, LlmClient llmClient,
                                    AiProperties props, AiResultCache cache) {
        log.info("[AI] Initializing LogAnalyzer (maxLogsPerRequest={}, windowMs={})",
                props.getAnalysis().getMaxLogsPerRequest(), props.getAnalysis().getWindowMs());
        return new LogAnalyzer(logStorage, llmClient, props, cache);
    }

    @Bean
    public ConversationQueryEngine conversationQueryEngine(TraceStorage traceStorage, LogStorage logStorage,
                                                            LlmClient llmClient, AiProperties props,
                                                            AiResultCache cache) {
        log.info("[AI] Initializing ConversationQueryEngine");
        return new ConversationQueryEngine(traceStorage, logStorage, llmClient, props, cache);
    }
}
