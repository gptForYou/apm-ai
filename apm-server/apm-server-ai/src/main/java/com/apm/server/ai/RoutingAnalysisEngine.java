package com.apm.server.ai;

import com.apm.common.model.LogDTO;
import com.apm.server.ai.agentscope.AgentScopeAnalysisEngine;
import com.apm.server.ai.dto.AiAnalysisRequest;
import com.apm.server.ai.dto.AiAnalysisResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Locale;

/**
 * 按 apm.ai.engine 路由；AgentScope 失败时记录不含密钥的告警并回退 Legacy。
 */
public class RoutingAnalysisEngine implements AnalysisEngine {

    private static final Logger log = LoggerFactory.getLogger(RoutingAnalysisEngine.class);

    private final AiProperties props;
    private final LegacyAnalysisEngine legacyEngine;
    private final AgentScopeAnalysisEngine agentScopeEngine;

    public RoutingAnalysisEngine(AiProperties props,
                                 LegacyAnalysisEngine legacyEngine,
                                 AgentScopeAnalysisEngine agentScopeEngine) {
        this.props = props;
        this.legacyEngine = legacyEngine;
        this.agentScopeEngine = agentScopeEngine;
    }

    @Override
    public AiAnalysisResponse analyze(AiAnalysisRequest request,
                                      List<LogDTO> errorLogs,
                                      List<AiAnalysisResponse.ErrorCluster> clusters,
                                      String logsBlock,
                                      long startTime,
                                      long endTime) {
        String engine = normalizeEngine(props.getEngine());
        if ("agentscope".equals(engine) && agentScopeEngine != null && agentScopeEngine.isAvailable()) {
            try {
                return agentScopeEngine.analyze(request, errorLogs, clusters, logsBlock, startTime, endTime);
            } catch (Exception e) {
                log.warn("[AI] AgentScope analysis failed, falling back to legacy: {}", safeMessage(e));
            }
        }
        return legacyEngine.analyze(request, errorLogs, clusters, logsBlock, startTime, endTime);
    }

    public static String normalizeEngine(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if ("agentscope".equals(value)) {
            return "agentscope";
        }
        if (!value.isEmpty() && !"legacy".equals(value)) {
            log.warn("[AI] Invalid apm.ai.engine '{}', falling back to legacy", value);
        }
        return "legacy";
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        if (message == null) {
            return error.getClass().getSimpleName();
        }
        message = message.replace('\n', ' ').replace('\r', ' ');
        return message.length() > 300 ? message.substring(0, 300) : message;
    }
}
