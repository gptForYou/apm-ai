package com.apm.server.ai.agentscope;

import com.apm.server.ai.agent.AnalysisTool;
import com.apm.server.agentscope.tool.AgentScopeSchemas;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolCallParam;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把现有 {@link AnalysisTool} 适配为 AgentScope {@link AgentTool}。
 *
 * <p>只读、单次请求内有效；参数/观察内容按 maxToolResultChars 截断，并在适配器层
 * 执行总工具调用上限（maxSteps * maxToolCallsPerStep）。</p>
 */
public class ReadOnlyAgentTool implements AgentTool {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Map<String, Map<String, Object>> PARAMETERS = buildParameters();

    private final AnalysisTool delegate;
    private final RunCollector collector;
    private final int maxResultChars;

    public ReadOnlyAgentTool(AnalysisTool delegate, RunCollector collector, int maxResultChars) {
        this.delegate = delegate;
        this.collector = collector;
        this.maxResultChars = Math.max(500, Math.min(20000, maxResultChars));
    }

    @Override
    public String getName() {
        return delegate.name();
    }

    @Override
    public String getDescription() {
        return delegate.description();
    }

    @Override
    public Map<String, Object> getParameters() {
        return PARAMETERS.getOrDefault(delegate.name(),
                AgentScopeSchemas.object(new LinkedHashMap<>(), List.of()));
    }

    @Override
    public boolean isReadOnly() {
        return true;
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        Map<String, Object> input = param == null || param.getInput() == null
                ? Map.of() : param.getInput();
        if (!collector.reserveCall()) {
            collector.record(delegate.name(), input, false,
                    "tool call budget reached", "");
            return Mono.just(ToolResultBlock.error(
                    "tool call budget reached; return the final JSON answer now"));
        }
        return Mono.fromCallable(() -> {
            JsonNode args = MAPPER.valueToTree(input);
            AnalysisTool.ToolResult result = delegate.execute(args);
            String observation = "status=" + (result.isSuccess() ? "success" : "failed")
                    + "\nsummary=" + result.getSummary();
            if (!result.getData().isEmpty()) {
                observation += "\ndata:\n" + truncate(result.getData(), maxResultChars);
            }
            collector.record(delegate.name(), input, result.isSuccess(),
                    result.getSummary(), observation);
            return result.isSuccess()
                    ? ToolResultBlock.text(observation)
                    : ToolResultBlock.error(observation);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private static Map<String, Map<String, Object>> buildParameters() {
        Map<String, Map<String, Object>> all = new LinkedHashMap<>();

        Map<String, Object> queryLogs = new LinkedHashMap<>();
        queryLogs.put("level", AgentScopeSchemas.string("ERROR|WARN|INFO|DEBUG (optional)"));
        queryLogs.put("keyword", AgentScopeSchemas.string("message substring filter (optional)"));
        queryLogs.put("service", AgentScopeSchemas.string("service name (optional)"));
        queryLogs.put("limit", AgentScopeSchemas.integer("max logs to return (1-50)", 1, 50));
        all.put("query_logs", AgentScopeSchemas.object(queryLogs, List.of()));

        Map<String, Object> getTrace = new LinkedHashMap<>();
        getTrace.put("traceId", AgentScopeSchemas.string("required trace id"));
        all.put("get_trace", AgentScopeSchemas.object(getTrace, List.of("traceId")));

        Map<String, Object> slowTraces = new LinkedHashMap<>();
        slowTraces.put("service", AgentScopeSchemas.string("service name (optional)"));
        slowTraces.put("onlyErrors", AgentScopeSchemas.bool("only error traces (optional)"));
        slowTraces.put("minDurationMs", AgentScopeSchemas.number("minimum duration in ms (optional)", 0.0));
        slowTraces.put("endpoint", AgentScopeSchemas.string("endpoint/operation filter (optional)"));
        slowTraces.put("limit", AgentScopeSchemas.integer("max traces to return (1-20)", 1, 20));
        all.put("query_slow_traces", AgentScopeSchemas.object(slowTraces, List.of()));

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("service", AgentScopeSchemas.string("service name (optional)"));
        metrics.put("name", AgentScopeSchemas.string("metric name (optional)"));
        metrics.put("limit", AgentScopeSchemas.integer("max samples to return (1-50)", 1, 50));
        all.put("query_metrics", AgentScopeSchemas.object(metrics, List.of()));

        all.put("get_service_topology", AgentScopeSchemas.object(new LinkedHashMap<>(), List.of()));
        all.put("list_services", AgentScopeSchemas.object(new LinkedHashMap<>(), List.of()));
        return all;
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength) + "...";
    }
}
