package com.apm.server.ai.agent;

import com.apm.common.model.JvmMetricDTO;
import com.apm.common.model.LogDTO;
import com.apm.common.model.SpanDTO;
import com.apm.common.model.TraceDTO;
import com.apm.server.storage.spi.JvmMetricStorage;
import com.apm.server.storage.spi.LogStorage;
import com.apm.server.storage.spi.TraceStorage;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Read-only tools exposed to the analysis agent:
 * query_logs, get_trace, query_slow_traces, query_metrics, list_services.
 * All list queries are restricted to the analysis request's time window and
 * clamp limits/string lengths so a tool call cannot pull unbounded data.
 */
public class ReadOnlyTools {

    private final LogStorage logStorage;
    private final TraceStorage traceStorage;
    private final JvmMetricStorage metricStorage;
    private final long startTime;
    private final long endTime;
    private final String defaultService;
    private final String defaultKeyword;
    private final int maxLogsPerTool;

    public ReadOnlyTools(LogStorage logStorage, TraceStorage traceStorage, JvmMetricStorage metricStorage,
                         long startTime, long endTime, String defaultService,
                         String defaultKeyword, int maxLogsPerTool) {
        this.logStorage = logStorage;
        this.traceStorage = traceStorage;
        this.metricStorage = metricStorage;
        this.startTime = startTime;
        this.endTime = endTime;
        this.defaultService = blankToNull(defaultService);
        this.defaultKeyword = blankToNull(defaultKeyword);
        this.maxLogsPerTool = Math.max(5, Math.min(50, maxLogsPerTool));
    }

    public Map<String, AnalysisTool> registry() {
        Map<String, AnalysisTool> tools = new LinkedHashMap<>();
        tools.put("query_logs", new QueryLogsTool());
        tools.put("get_trace", new GetTraceTool());
        tools.put("query_slow_traces", new QuerySlowTracesTool());
        tools.put("query_metrics", new QueryMetricsTool());
        tools.put("get_service_topology", new TopologyTool());
        tools.put("list_services", new ListServicesTool());
        return tools;
    }

    /** Tool catalog for the system prompt. */
    public String describeAll() {
        StringBuilder sb = new StringBuilder();
        for (AnalysisTool tool : registry().values()) {
            sb.append("- ").append(tool.name()).append(": ").append(tool.description()).append("\n");
        }
        return sb.toString();
    }

    private class QueryLogsTool implements AnalysisTool {
        @Override public String name() { return "query_logs"; }

        @Override
        public String description() {
            return "Search logs within the analysis time window. Arguments: "
                    + "{\"level\":\"ERROR|WARN|INFO|DEBUG (optional)\","
                    + "\"keyword\":\"message substring filter (optional)\","
                    + "\"service\":\"service name (optional, defaults to request service)\","
                    + "\"limit\":1-" + maxLogsPerTool + " (optional, default 20)}";
        }

        @Override
        public ToolResult execute(JsonNode args) {
            try {
                String level = text(args, "level");
                level = level == null ? null : level.trim().toUpperCase(Locale.ROOT);
                if (level != null && ("ALL".equals(level) || "*".equals(level))) {
                    level = null;
                }
                String keyword = text(args, "keyword");
                if (keyword == null) {
                    keyword = defaultKeyword;
                }
                String service = text(args, "service");
                if (service == null) {
                    service = defaultService;
                }
                int limit = integer(args, "limit", 20, 1, maxLogsPerTool);
                List<LogDTO> logs = logStorage.queryLogs(startTime, endTime,
                        blankToNull(service), blankToNull(level), null, keyword, limit, 0);
                if (logs == null) {
                    logs = Collections.emptyList();
                }
                StringBuilder data = new StringBuilder();
                for (LogDTO l : logs) {
                    data.append(formatLog(l)).append("\n");
                }
                return ToolResult.success("found " + logs.size() + " log(s)", data.toString());
            } catch (Exception e) {
                return ToolResult.failure("query_logs failed: " + e.getMessage());
            }
        }
    }

    private class GetTraceTool implements AnalysisTool {
        @Override public String name() { return "get_trace"; }

        @Override
        public String description() {
            return "Get the complete spans, errors and tags of one trace by traceId. Arguments: "
                    + "{\"traceId\":\"required trace id\"}";
        }

        @Override
        public ToolResult execute(JsonNode args) {
            String traceId = text(args, "traceId");
            if (traceId == null || traceId.length() > 128) {
                return ToolResult.failure("traceId is required and must be <= 128 chars");
            }
            try {
                TraceDTO trace = traceStorage.getTrace(traceId);
                if (trace == null) {
                    return ToolResult.failure("trace not found: " + traceId);
                }
                List<SpanDTO> spans = trace.getSpans() == null ? Collections.emptyList() : trace.getSpans();
                StringBuilder data = new StringBuilder();
                data.append("traceId=").append(trace.getTraceId())
                        .append(" service=").append(safe(trace.getServiceName()))
                        .append(" endpoint=").append(safe(trace.getEndpoint()))
                        .append(" duration=").append(trace.getDuration()).append("ms")
                        .append(" error=").append(trace.isError())
                        .append(" start=").append(iso(trace.getStartTime()))
                        .append(" spans=").append(spans.size()).append("\n");
                int spanLimit = Math.min(spans.size(), 50);
                for (int i = 0; i < spanLimit; i++) {
                    SpanDTO span = spans.get(i);
                    long spanDuration = Math.max(0L, span.getEndTime() - span.getStartTime());
                    data.append("  span#").append(i + 1)
                            .append(" id=").append(safe(span.getSpanId()))
                            .append(" parent=").append(safe(span.getParentSpanId()))
                            .append(" type=").append(safe(span.getSpanType()))
                            .append(" layer=").append(safe(span.getSpanLayer()))
                            .append(" op=").append(safe(span.getOperationName()))
                            .append(" service=").append(safe(span.getServiceName()))
                            .append(" duration=").append(spanDuration).append("ms")
                            .append(" error=").append(span.isError()).append("\n");
                    if (span.getErrorClass() != null || span.getErrorMessage() != null) {
                        data.append("    error=").append(safe(span.getErrorClass()))
                                .append(": ").append(truncate(span.getErrorMessage(), 300)).append("\n");
                    }
                    if (span.getErrorStack() != null && !span.getErrorStack().isEmpty()) {
                        data.append("    stack=").append(truncate(oneLine(span.getErrorStack()), 400)).append("\n");
                    }
                    if (span.getPeer() != null && !span.getPeer().isEmpty()) {
                        data.append("    peer=").append(safe(span.getPeer())).append("\n");
                    }
                    if (span.getTags() != null && !span.getTags().isEmpty()) {
                        data.append("    tags=").append(truncate(String.valueOf(span.getTags()), 400)).append("\n");
                    }
                }
                if (spans.size() > spanLimit) {
                    data.append("  ... ").append(spans.size() - spanLimit).append(" more spans omitted\n");
                }
                return ToolResult.success("trace spans=" + spans.size()
                        + " duration=" + trace.getDuration() + "ms error=" + trace.isError(), data.toString());
            } catch (Exception e) {
                return ToolResult.failure("get_trace failed: " + e.getMessage());
            }
        }
    }

    private class QuerySlowTracesTool implements AnalysisTool {
        @Override public String name() { return "query_slow_traces"; }

        @Override
        public String description() {
            return "Query slow traces in the analysis time window, sorted by duration descending. Arguments: "
                    + "{\"service\":\"service name (optional)\","
                    + "\"onlyErrors\":true|false (optional),"
                    + "\"minDurationMs\":number (optional, 0 = no minimum),"
                    + "\"endpoint\":\"endpoint/operation filter (optional)\","
                    + "\"limit\":1-20 (optional, default 10)}";
        }

        @Override
        public ToolResult execute(JsonNode args) {
            try {
                String service = text(args, "service");
                if (service == null) {
                    service = defaultService;
                }
                Boolean onlyErrors = bool(args, "onlyErrors");
                long minDuration = longValue(args, "minDurationMs", 0L, 0L, 3_600_000L);
                String endpoint = text(args, "endpoint");
                int limit = integer(args, "limit", 10, 1, 20);
                List<TraceDTO> traces = traceStorage.queryTraces(
                        blankToNull(service), startTime, endTime, limit, 0,
                        null, blankToNull(endpoint), onlyErrors, minDuration, 0L,
                        "duration", "desc");
                if (traces == null) {
                    traces = Collections.emptyList();
                }
                StringBuilder data = new StringBuilder();
                for (TraceDTO t : traces) {
                    data.append("traceId=").append(t.getTraceId())
                            .append(" service=").append(safe(t.getServiceName()))
                            .append(" endpoint=").append(safe(t.getEndpoint()))
                            .append(" duration=").append(t.getDuration()).append("ms")
                            .append(" error=").append(t.isError())
                            .append(" start=").append(iso(t.getStartTime())).append("\n");
                }
                return ToolResult.success("found " + traces.size() + " trace(s)", data.toString());
            } catch (Exception e) {
                return ToolResult.failure("query_slow_traces failed: " + e.getMessage());
            }
        }
    }

    private class QueryMetricsTool implements AnalysisTool {
        @Override public String name() { return "query_metrics"; }

        @Override
        public String description() {
            return "Query JVM metric samples within the analysis time window. Arguments: "
                    + "{\"service\":\"service name (optional)\","
                    + "\"name\":\"metric name, e.g. jvm.heap.used (optional)\","
                    + "\"limit\":1-50 (optional, default 20)}";
        }

        @Override
        public ToolResult execute(JsonNode args) {
            try {
                String service = text(args, "service");
                if (service == null) {
                    service = defaultService;
                }
                String name = text(args, "name");
                int limit = integer(args, "limit", 20, 1, 50);
                List<JvmMetricDTO> metrics = metricStorage.queryMetrics(
                        startTime, endTime, blankToNull(service), blankToNull(name), limit, 0);
                if (metrics == null) {
                    metrics = Collections.emptyList();
                }
                StringBuilder data = new StringBuilder();
                for (JvmMetricDTO m : metrics) {
                    data.append(iso(m.getTimestamp()))
                            .append(" service=").append(safe(m.getServiceName()))
                            .append(" name=").append(safe(m.getName()))
                            .append(" value=").append(m.getValue());
                    if (m.getServiceInstance() != null && !m.getServiceInstance().isEmpty()) {
                        data.append(" instance=").append(m.getServiceInstance());
                    }
                    data.append("\n");
                }
                return ToolResult.success("found " + metrics.size() + " metric sample(s)", data.toString());
            } catch (Exception e) {
                return ToolResult.failure("query_metrics failed: " + e.getMessage());
            }
        }
    }

    private class TopologyTool implements AnalysisTool {
        @Override public String name() { return "get_service_topology"; }

        @Override
        public String description() {
            return "Derive observed service-to-peer dependencies from EXIT spans in the analysis time window. "
                    + "Arguments: {}";
        }

        @Override
        public ToolResult execute(JsonNode args) {
            try {
                List<SpanDTO> exitSpans = traceStorage.queryExitSpans(startTime);
                if (exitSpans == null) {
                    exitSpans = Collections.emptyList();
                }
                Map<String, Integer> edges = new LinkedHashMap<>();
                long matched = 0;
                for (SpanDTO span : exitSpans) {
                    if (span == null) continue;
                    if (span.getStartTime() > endTime) continue;
                    String source = blankToNull(span.getServiceName());
                    String target = blankToNull(span.getPeer());
                    if (target == null) {
                        target = blankToNull(span.getOperationName());
                    }
                    if (source == null || target == null) continue;
                    matched++;
                    String edge = source + " -> " + target;
                    if (edges.containsKey(edge) || edges.size() < 100) {
                        edges.merge(edge, 1, Integer::sum);
                    }
                }
                List<Map.Entry<String, Integer>> sorted = new ArrayList<>(edges.entrySet());
                Collections.sort(sorted, (a, b) -> Integer.compare(b.getValue(), a.getValue()));
                StringBuilder data = new StringBuilder();
                for (Map.Entry<String, Integer> e : sorted) {
                    data.append(e.getKey()).append(" calls=").append(e.getValue()).append("\n");
                }
                return ToolResult.success("matched " + matched + " EXIT span(s), " + sorted.size() + " edge(s)",
                        data.toString());
            } catch (Exception e) {
                return ToolResult.failure("get_service_topology failed: " + e.getMessage());
            }
        }
    }

    private class ListServicesTool implements AnalysisTool {
        @Override public String name() { return "list_services"; }

        @Override
        public String description() {
            return "List observed service names (from traces and JVM metrics). Arguments: {}";
        }

        @Override
        public ToolResult execute(JsonNode args) {
            try {
                Set<String> services = new LinkedHashSet<>();
                List<String> traced = traceStorage.queryServiceNames(startTime);
                if (traced != null) {
                    services.addAll(traced);
                }
                List<String> metricServices = metricStorage.listServices();
                if (metricServices != null) {
                    services.addAll(metricServices);
                }
                services.removeIf(s -> s == null || s.trim().isEmpty());
                List<String> sorted = new ArrayList<>(services);
                Collections.sort(sorted);
                return ToolResult.success("found " + sorted.size() + " service(s)",
                        String.join(", ", sorted));
            } catch (Exception e) {
                return ToolResult.failure("list_services failed: " + e.getMessage());
            }
        }
    }

    // ---- helpers ----

    private static String formatLog(LogDTO l) {
        StringBuilder sb = new StringBuilder();
        sb.append(iso(l.getTimestamp()))
                .append(" [").append(safe(l.getLevel())).append("] ")
                .append("service=").append(safe(l.getServiceName()));
        if (l.getTraceId() != null && !l.getTraceId().isEmpty()) {
            sb.append(" traceId=").append(l.getTraceId());
        }
        sb.append(" | ").append(truncate(oneLine(l.getMessage()), 300));
        if (l.getStackTrace() != null && !l.getStackTrace().isEmpty()) {
            sb.append(" | stack=").append(truncate(oneLine(l.getStackTrace()), 300));
        }
        return sb.toString();
    }

    private static String text(JsonNode args, String field) {
        if (args == null || !args.has(field)) {
            return null;
        }
        JsonNode node = args.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        String value = node.asText("").trim();
        if (value.length() > 300) {
            value = value.substring(0, 300);
        }
        return value.isEmpty() ? null : value;
    }

    private static int integer(JsonNode args, String field, int defaultValue, int min, int max) {
        if (args == null || !args.has(field)) {
            return defaultValue;
        }
        JsonNode node = args.get(field);
        try {
            int value = node.isNumber() ? node.asInt() : Integer.parseInt(node.asText().trim());
            return Math.max(min, Math.min(max, value));
        } catch (Exception ignored) {
            return defaultValue;
        }
    }

    private static long longValue(JsonNode args, String field, long defaultValue, long min, long max) {
        if (args == null || !args.has(field)) {
            return defaultValue;
        }
        JsonNode node = args.get(field);
        try {
            long value = node.isNumber() ? node.asLong() : Long.parseLong(node.asText().trim());
            return Math.max(min, Math.min(max, value));
        } catch (Exception ignored) {
            return defaultValue;
        }
    }

    private static Boolean bool(JsonNode args, String field) {
        if (args == null || !args.has(field)) {
            return null;
        }
        JsonNode node = args.get(field);
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        String text = node.asText("").trim();
        if ("true".equalsIgnoreCase(text)) return Boolean.TRUE;
        if ("false".equalsIgnoreCase(text)) return Boolean.FALSE;
        return null;
    }

    private static String blankToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static String oneLine(String value) {
        if (value == null) return "";
        return value.replace('\r', ' ').replace('\n', ' ').replaceAll("\\s+", " ").trim();
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) return "";
        return value.length() <= maxLength ? value : value.substring(0, maxLength) + "...";
    }

    private static String iso(long epochMs) {
        if (epochMs <= 0) return "";
        return DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(epochMs));
    }
}
