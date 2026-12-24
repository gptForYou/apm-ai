package com.apm.server.ai.agentscope;

import com.apm.common.model.LogDTO;
import com.apm.server.agentscope.AgentScopeException;
import com.apm.server.agentscope.AgentScopeHarnessFactory;
import com.apm.server.agentscope.AgentScopeModelFactory;
import com.apm.server.agentscope.AgentScopeModelOptions;
import com.apm.server.agentscope.AgentScopeProperties;
import com.apm.server.agentscope.AgentScopeSandboxFactory;
import com.apm.server.agentscope.AgentScopeStateStoreFactory;
import com.apm.server.agentscope.AgentScopeStreamCollector;
import com.apm.server.agentscope.AgentScopeUsage;
import com.apm.server.agentscope.HarnessAgentSpec;
import com.apm.server.ai.AiProperties;
import com.apm.server.ai.agent.AnalysisTool;
import com.apm.server.ai.agent.ReadOnlyTools;
import com.apm.server.ai.dto.AiAnalysisRequest;
import com.apm.server.ai.dto.AiAnalysisResponse;
import com.apm.server.ai.dto.TokenUsage;
import com.apm.server.ai.prompt.PromptTemplates;
import com.apm.server.storage.spi.JvmMetricStorage;
import com.apm.server.storage.spi.LogStorage;
import com.apm.server.storage.spi.TraceStorage;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.filesystem.spec.SandboxFilesystemSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * AgentScope HarnessAgent 只读分析引擎。
 *
 * <p>每次请求新建只读 ReadOnlyTools、Toolkit、RunCollector 与 HarnessAgent，并在 finally 中
 * close()。仅注册 6 个只读工具；filesystem/shell/web/memory/compaction/transcript/subagent/
 * skills/plan mode 等由共享 Harness 工厂显式关闭。状态存储与沙箱只作为后端选择。</p>
 */
public class AgentScopeAnalysisEngine {

    private static final Logger log = LoggerFactory.getLogger(AgentScopeAnalysisEngine.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AiProperties props;
    private final AgentScopeProperties agentScopeProperties;
    private final LogStorage logStorage;
    private final TraceStorage traceStorage;
    private final JvmMetricStorage metricStorage;
    private final AgentScopeHarnessFactory harnessFactory;
    private final AgentScopeModelFactory modelFactory;
    private final AgentScopeStateStoreFactory stateStoreFactory;
    private final AgentScopeSandboxFactory sandboxFactory;

    public AgentScopeAnalysisEngine(AiProperties props,
                                    AgentScopeProperties agentScopeProperties,
                                    LogStorage logStorage,
                                    TraceStorage traceStorage,
                                    JvmMetricStorage metricStorage,
                                    AgentScopeHarnessFactory harnessFactory,
                                    AgentScopeModelFactory modelFactory,
                                    AgentScopeStateStoreFactory stateStoreFactory,
                                    AgentScopeSandboxFactory sandboxFactory) {
        this.props = props;
        this.agentScopeProperties = agentScopeProperties;
        this.logStorage = logStorage;
        this.traceStorage = traceStorage;
        this.metricStorage = metricStorage;
        this.harnessFactory = harnessFactory;
        this.modelFactory = modelFactory;
        this.stateStoreFactory = stateStoreFactory;
        this.sandboxFactory = sandboxFactory;
    }

    public boolean isAvailable() {
        return harnessFactory != null && harnessFactory.isEngineEnabled();
    }

    public AiAnalysisResponse analyze(AiAnalysisRequest request,
                                      List<LogDTO> errorLogs,
                                      List<AiAnalysisResponse.ErrorCluster> clusters,
                                      String logsBlock,
                                      long startTime,
                                      long endTime) {
        AiProperties.Agent cfg = props.getAnalysis().getAgent();
        int maxSteps = clamp(cfg == null ? 4 : cfg.getMaxSteps(), 1, 8);
        int maxCallsPerStep = clamp(cfg == null ? 3 : cfg.getMaxToolCallsPerStep(), 1, 5);
        int maxResultChars = clamp(cfg == null ? 4000 : cfg.getMaxToolResultChars(), 500, 20000);
        long maxDurationMs = clamp(cfg == null ? 120000L : cfg.getMaxDurationMs(), 1000L, 600000L);
        int maxLogsPerTool = props.getAnalysis().getMaxLogsPerRequest();

        ReadOnlyTools readOnlyTools = new ReadOnlyTools(logStorage, traceStorage, metricStorage,
                startTime, endTime, request.getService(), request.getKeyword(), maxLogsPerTool);
        RunCollector collector = new RunCollector(maxSteps * maxCallsPerStep);
        Toolkit toolkit = new Toolkit();
        for (AnalysisTool tool : readOnlyTools.registry().values()) {
            toolkit.registerAgentTool(new ReadOnlyAgentTool(tool, collector, maxResultChars));
        }

        String systemPrompt = PromptTemplates.ANALYSIS_AGENTSCOPE.systemPrompt()
                .replace("{{TOOL_DESCRIPTIONS}}", readOnlyTools.describeAll().trim())
                .replace("{{MAX_TOOL_CALLS}}", String.valueOf(maxCallsPerStep));
        String window = "start=" + startTime + " (" + iso(startTime) + "), end=" + endTime
                + " (" + iso(endTime) + ")";
        String serviceLabel = request.getService() == null || request.getService().trim().isEmpty()
                ? "all services" : request.getService().trim();
        String initialMessage = PromptTemplates.ANALYSIS_AGENTSCOPE.formatUserMessage(
                serviceLabel, (long) errorLogs.size(), logsBlock, window, request.getKeyword());

        AgentScopeProperties asp = agentScopeProperties == null
                ? new AgentScopeProperties() : agentScopeProperties;
        AgentScopeModelOptions modelOptions = new AgentScopeModelOptions()
                .endpoint(props.getLlm().getEndpoint())
                .apiKey(props.getLlm().getApiKey())
                .model(props.getLlm().getModel())
                .timeoutMs(props.getLlm().getTimeoutMs())
                .maxTokens(props.getLlm().getMaxTokens())
                .temperature(props.getLlm().getTemperature())
                .topP(props.getLlm().getTopP())
                .topK(props.getLlm().getTopK())
                .frequencyPenalty(props.getLlm().getFrequencyPenalty())
                .presencePenalty(props.getLlm().getPresencePenalty())
                .stop(props.getLlm().getStop())
                .seed(props.getLlm().getSeed())
                .extraBody(props.getLlm().getExtraBody());

        OpenAIChatModel model = modelFactory.createChatModel(modelOptions);
        GenerateOptions generateOptions = modelFactory.createGenerateOptions(modelOptions);
        ExecutionConfig executionConfig = modelFactory.createExecutionConfig(props.getLlm().getTimeoutMs());
        AgentStateStore stateStore = stateStoreFactory.create(asp);
        SandboxFilesystemSpec sandboxSpec = null;
        String sandboxMode = sandboxFactory.normalizeSandbox(asp.getSandbox());
        if ("docker".equals(sandboxMode)) {
            if (!"autonomous".equalsIgnoreCase(props.getAutonomy().getStage())) {
                log.warn("[AgentScope] sandbox=docker is only allowed at autonomy stage autonomous; ignoring");
            } else {
                sandboxSpec = sandboxFactory.create(asp);
                if (sandboxSpec != null && !sandboxFactory.isDockerAvailable()) {
                    throw new AgentScopeException("docker sandbox is not available; fallback to legacy");
                }
            }
        }

        HarnessAgent agent = harnessFactory.create(new HarnessAgentSpec()
                .name("apm-analysis-agent")
                .description("APM read-only analysis agent")
                .sysPrompt(systemPrompt)
                .model(model)
                .toolkit(toolkit)
                .maxIters(maxSteps)
                .generateOptions(generateOptions)
                .modelExecutionConfig(executionConfig)
                .toolExecutionConfig(executionConfig)
                .stateStore(stateStore)
                .sandboxSpec(sandboxSpec));

        try {
            RuntimeContext runtimeContext = RuntimeContext.builder()
                    .userId("apm-analysis")
                    .sessionId("analysis-" + UUID.randomUUID())
                    .put("apm.analysis.collector", collector)
                    .build();
            Msg userMessage = Msg.builder()
                    .role(MsgRole.USER)
                    .textContent(initialMessage)
                    .build();
            AgentScopeStreamCollector streamCollector = new AgentScopeStreamCollector();
            agent.streamEvents(List.of(userMessage), runtimeContext)
                    .doOnNext(streamCollector)
                    .timeout(Duration.ofMillis(maxDurationMs))
                    .blockLast();

            String finalText = streamCollector.getFinalText();
            if (finalText == null || finalText.trim().isEmpty()) {
                throw new AgentScopeException("harness agent returned no final text");
            }
            JsonNode node = parseJsonObject(finalText);
            if (node == null) {
                throw new AgentScopeException("harness agent final response is not a valid JSON object");
            }
            return buildResponse(node, finalText, collector, streamCollector.getUsage());
        } finally {
            try {
                agent.close();
            } catch (Exception e) {
                log.warn("[AgentScope] Failed to close harness agent: {}", safeMessage(e));
            }
        }
    }

    private AiAnalysisResponse buildResponse(JsonNode node, String raw,
                                             RunCollector collector, AgentScopeUsage usage) {
        AiAnalysisResponse resp = new AiAnalysisResponse();
        String rootCause = node.path("rootCause").asText("").trim();
        if (rootCause.isEmpty()) {
            throw new AgentScopeException("harness agent final JSON has no rootCause");
        }
        resp.setRootCause(rootCause);
        resp.setSuggestions(toStringList(node.get("suggestions")));
        resp.setEvidence(toStringList(node.get("evidence")));
        resp.setModel(props.getLlm().getModel());
        resp.setRawResponse(raw);
        resp.setSteps(collector.snapshotSteps());
        resp.setToolCallCount(collector.getToolCallCount());
        resp.setAgentUsed(true);
        resp.setTokenUsage(toTokenUsage(usage));
        return resp;
    }

    private static TokenUsage toTokenUsage(AgentScopeUsage usage) {
        if (usage == null || usage.isEmpty()) {
            return TokenUsage.zero();
        }
        TokenUsage tokenUsage = new TokenUsage(usage.getPromptTokens(), usage.getCompletionTokens(),
                usage.getTotalTokens(), usage.getCachedTokens());
        tokenUsage.setCalls(usage.getCalls());
        return tokenUsage;
    }

    private static JsonNode parseJsonObject(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            String text = raw.trim();
            if (text.startsWith("```")) {
                text = text.replaceFirst("^```(?:json)?\\s*", "");
                if (text.endsWith("```")) {
                    text = text.substring(0, text.length() - 3);
                }
            }
            int first = text.indexOf('{');
            int last = text.lastIndexOf('}');
            if (first >= 0 && last > first) {
                text = text.substring(first, last + 1);
            }
            JsonNode node = MAPPER.readTree(text.trim());
            return node != null && node.isObject() ? node : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static List<String> toStringList(JsonNode node) {
        if (node == null || !node.isArray()) {
            return Collections.emptyList();
        }
        List<String> list = new ArrayList<>();
        for (JsonNode item : node) {
            String value = item.isTextual() ? item.asText() : item.toString();
            if (value != null && !value.trim().isEmpty()) {
                list.add(value.trim());
            }
        }
        return list;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static long clamp(long value, long min, long max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String iso(long epochMs) {
        if (epochMs <= 0) {
            return "";
        }
        return DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(epochMs));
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
