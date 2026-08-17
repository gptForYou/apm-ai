package com.apm.server.diagnose;

import com.apm.common.model.SpanDTO;
import com.apm.common.model.TraceDTO;
import com.apm.server.storage.spi.TraceStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Arthas 诊断服务 —— 命令构建 / 执行 / 限流 / 结果摘要与内存注册表。
 * <p>
 * 触发方式：
 * - 手动：POST /api/diagnose 直接下发命令，或按 traceId 自动定位最慢/异常方法
 * - 自动：AutoDiagnoseScheduler 轮询慢/异常 Trace 后回调本服务
 */
@Service
public class ArthasDiagnoseService {

    private static final Logger logger = LoggerFactory.getLogger(ArthasDiagnoseService.class);

    public static final String REASON_MANUAL = "MANUAL";
    public static final String REASON_SLOW = "SLOW";
    public static final String REASON_ERROR = "ERROR";

    private final ArthasDiagnoseProperties properties;
    private final ArthasCommandGateway gateway;
    private final TraceStorage traceStorage;
    private final ArthasInstanceRegistry instanceRegistry;

    /** 结果注册表：id -> 结果 */
    private final ConcurrentHashMap<String, DiagnoseResult> resultsById = new ConcurrentHashMap<>();
    /** 结果有序列表（最新在前），容量受 maxResults 限制 */
    private final ConcurrentLinkedDeque<DiagnoseResult> recentResults = new ConcurrentLinkedDeque<>();

    /** 限流时间戳队列 */
    private final LinkedList<Long> autoTimestamps = new LinkedList<>();
    private final LinkedList<Long> manualTimestamps = new LinkedList<>();

    private final AtomicInteger diagnoseCount = new AtomicInteger();

    public ArthasDiagnoseService(ArthasDiagnoseProperties properties,
                                 ArthasCommandGateway gateway,
                                 TraceStorage traceStorage,
                                 ArthasInstanceRegistry instanceRegistry) {
        this.properties = properties;
        this.gateway = gateway;
        this.traceStorage = traceStorage;
        this.instanceRegistry = instanceRegistry;
    }

    // ------------------------------------------------------------------
    // 对外入口
    // ------------------------------------------------------------------

    /**
     * 执行一条诊断命令
     */
    public DiagnoseResult run(String command, String serviceName, String instanceId, String traceId,
                              String reason, String targetClass, String targetMethod) {
        String cmd = command == null ? "" : command.trim();
        if (cmd.isEmpty()) {
            return failed("命令为空");
        }
        if (!properties.isEnabled()) {
            return failed("诊断模块已关闭 (apm.diagnose.enabled=false)");
        }
        if (!allow(REASON_MANUAL.equals(reason) ? manualTimestamps : autoTimestamps,
                REASON_MANUAL.equals(reason)
                        ? properties.getManualRateLimitPerMinute()
                        : properties.getAutoRateLimitPerMinute())) {
            return failed("触发频率超限，请稍后再试");
        }

        long start = System.currentTimeMillis();
        DiagnoseResult result = DiagnoseResult.builder()
                .id(newTraceId())
                .reason(reason == null ? REASON_MANUAL : reason)
                .serviceName(serviceName)
                .instanceId(instanceId)
                .traceId(traceId)
                .targetClass(targetClass)
                .targetMethod(targetMethod)
                .command(cmd)
                .createdAt(start)
                .state("RUNNING")
                .build();

        try {
            String targetBaseUrl = resolveTargetBaseUrl(serviceName, instanceId);
            result.setTargetBaseUrl(targetBaseUrl);
            if (serviceName != null && !serviceName.trim().isEmpty()
                    && !properties.getTargets().containsKey(serviceName)
                    && !properties.getTargets().isEmpty()
                    && !hasRegistryUrl(serviceName, instanceId)) {
                logger.warn("[Diagnose] 服务 {} 未在 apm.diagnose.targets 中配置且无实例自报 Arthas，将回退默认 base-url={}", serviceName, targetBaseUrl);
            }
            ArthasExecResult exec = gateway.exec(cmd, properties.getExecTimeoutMs(), targetBaseUrl);
            result.setDurationMs(System.currentTimeMillis() - start);
            String captured = summarize(cmd, exec.getResults());
            boolean hasData = hasCapturedData(exec.getResults());
            if (exec.isOk()) {
                result.setState("SUCCEEDED");
                result.setSummary(captured);
            } else if (exec.isTimeExpired()) {
                // 超时中断时可能已捕获到部分命中（trace/watch/stack 等），仍应保留
                if (!hasData) {
                    result.setState("TIMEOUT");
                    result.setSummary("命令执行超时，未捕获到命中");
                } else {
                    result.setState("SUCCEEDED");
                    result.setSummary(captured + "\n(注: 命令执行超时被中断，仅捕获到部分命中)");
                }
            } else {
                result.setState("FAILED");
                result.setSummary(buildFailureSummary(exec));
            }
            result.setRawJson(exec.getRawJson());
        } catch (Exception e) {
            result.setState("ERROR");
            result.setDurationMs(System.currentTimeMillis() - start);
            result.setSummary("执行异常: " + e.getMessage());
            logger.warn("[Diagnose] 命令执行失败 {}: {}", cmd, e.getMessage());
        }

        store(result);
        return result;
    }

    /**
     * 按 traceId 自动定位目标方法并触发诊断
     *
     * @param traceId 目标链路
     * @param reason  SLOW / ERROR
     */
    public DiagnoseResult runForTrace(String traceId, String reason) {
        TraceDTO trace = traceStorage.getTrace(traceId);
        if (trace == null) {
            return storeFailed("未找到 traceId=" + traceId, traceId, reason, null, null);
        }

        String[] clazzMethod = pickTargetClassNameMethod(trace.getSpans(), REASON_ERROR.equals(reason));
        if (clazzMethod == null) {
            return storeFailed("该链路无可用「类.方法」目标 span（无法定位 stack/trace）",
                    traceId, reason, trace.getServiceName(), trace.getServiceInstance());
        }

        boolean slow = REASON_SLOW.equals(reason);
        String command = slow
                ? buildSlowCommand(clazzMethod[0], clazzMethod[1])
                : buildErrorCommand(clazzMethod[0], clazzMethod[1]);

        DiagnoseResult result = run(command, trace.getServiceName(), trace.getServiceInstance(), traceId, reason,
                clazzMethod[0], clazzMethod[1]);
        if (slow) {
            String slowList = buildSlowMethodList(trace.getSpans());
            if (slowList != null && !slowList.isEmpty()) {
                result.setSummary(slowList + "\n\n" + result.getSummary());
            }
        }
        return result;
    }

    public List<DiagnoseResult> list(int limit, String traceId) {
        if (limit <= 0) limit = 50;
        List<DiagnoseResult> all = new ArrayList<>(recentResults);
        if (traceId != null && !traceId.trim().isEmpty()) {
            String key = traceId.trim().toLowerCase();
            all = all.stream()
                    .filter(r -> r.getTraceId() != null && r.getTraceId().toLowerCase().contains(key))
                    .collect(java.util.stream.Collectors.toList());
        }
        return all.size() > limit ? all.subList(0, limit) : all;
    }

    public DiagnoseResult get(String id) {
        return resultsById.get(id);
    }

    public int count() {
        return diagnoseCount.get();
    }

    /**
     * 已注册实例列表（供 UI 选择诊断目标）
     */
    public List<ArthasInstanceRegistry.InstanceInfo> listInstances() {
        return instanceRegistry.list();
    }

    // ------------------------------------------------------------------
    // Arthas 地址路由
    // ------------------------------------------------------------------

    /**
     * 解析命令应发送到的 Arthas Http API 地址：
     * 优先取该实例自报的 arthasUrl（Agent 内自attach 后上报，最精确），
     * 未自报时使用 server 侧配置 apm.diagnose.targets 按服务名，最终回退 base-url。
     */
    String resolveTargetBaseUrl(String serviceName, String instanceId) {
        ArthasInstanceRegistry.InstanceInfo inst = pickInstance(serviceName, instanceId);
        if (inst != null && inst.getArthasUrl() != null && !inst.getArthasUrl().trim().isEmpty()) {
            return inst.getArthasUrl().trim();
        }
        return properties.resolveBaseUrl(serviceName);
    }

    private boolean hasRegistryUrl(String serviceName, String instanceId) {
        ArthasInstanceRegistry.InstanceInfo inst = pickInstance(serviceName, instanceId);
        return inst != null && inst.getArthasUrl() != null && !inst.getArthasUrl().trim().isEmpty();
    }

    private ArthasInstanceRegistry.InstanceInfo pickInstance(String serviceName, String instanceId) {
        ArthasInstanceRegistry.InstanceInfo inst = instanceRegistry.get(serviceName, instanceId);
        if (inst == null) {
            inst = instanceRegistry.getByService(serviceName);
        }
        return inst;
    }

    // ------------------------------------------------------------------
    // 命令构建与目标选择
    // ------------------------------------------------------------------

    String buildSlowCommand(String clazz, String method) {
        long thresholdUs = Math.max(1, properties.getSlowMethodThresholdMs()) * 1000L;
        return String.format("trace %s %s -n 5 '#cost>%d'", clazz, method, thresholdUs);
    }

    String buildErrorCommand(String clazz, String method) {
        return String.format("stack %s %s -n 3", clazz, method);
    }

    /**
     * 选取最近/最慢的可定位 span：优先 LOCAL（类.方法），其次任意类型带「类.方法」的 span。
     * ERROR 场景仅接受错误 span；SLOW 场景取跨度最大者，保证 stack/trace 命令可用。
     */
    private String[] pickTargetClassNameMethod(List<SpanDTO> spans, boolean error) {
        if (spans == null || spans.isEmpty()) return null;
        SpanDTO local = null;
        SpanDTO any = null;
        long localDur = -1;
        long anyDur = -1;
        for (SpanDTO s : spans) {
            String op = s.getOperationName();
            if (op == null || op.indexOf('.') <= 0) {
                continue;
            }
            boolean errFlag = s.isError() || s.getErrorKind() != null;
            if (error && !errFlag) {
                continue;
            }
            long dur = Math.max(0, s.getEndTime() - s.getStartTime());
            if (("LOCAL".equalsIgnoreCase(s.getSpanType()) && local == null)
                    || ("LOCAL".equalsIgnoreCase(s.getSpanType()) && dur > localDur)) {
                local = s;
                localDur = dur;
            }
            if (any == null || dur > anyDur) {
                any = s;
                anyDur = dur;
            }
        }
        SpanDTO target = local != null ? local : any;
        if (target == null) {
            return null;
        }
        return splitClassMethod(target.getOperationName());
    }

    private long spanDuration(SpanDTO s) {
        return Math.max(0, s.getEndTime() - s.getStartTime());
    }

    /**
     * 从已上报的链路 span 中即时列出耗时超过 slow-method-threshold-ms 的方法（无需等待 arthas）。
     */
    private String buildSlowMethodList(List<SpanDTO> spans) {
        if (spans == null || spans.isEmpty()) {
            return null;
        }
        List<SpanDTO> slow = new ArrayList<>();
        for (SpanDTO s : spans) {
            if (s.getOperationName() == null || s.getOperationName().trim().isEmpty()) {
                continue;
            }
            if (spanDuration(s) >= properties.getSlowMethodThresholdMs()) {
                slow.add(s);
            }
        }
        if (slow.isEmpty()) {
            return null;
        }
        slow.sort((a, b) -> Long.compare(spanDuration(b), spanDuration(a)));
        StringBuilder sb = new StringBuilder("[slow] 链路中耗时>=")
                .append(properties.getSlowMethodThresholdMs()).append("ms 的方法:");
        for (SpanDTO s : slow) {
            sb.append('\n').append("  ")
              .append(s.getSpanType() == null ? "SPAN" : s.getSpanType()).append(' ')
              .append(s.getOperationName()).append(": ").append(spanDuration(s)).append(" ms");
        }
        return sb.toString();
    }

    private String[] splitClassMethod(String operationName) {
        int idx = operationName.lastIndexOf('.');
        if (idx <= 0) {
            return new String[]{operationName, "doSomething"};
        }
        return new String[]{operationName.substring(0, idx), operationName.substring(idx + 1)};
    }

    // ------------------------------------------------------------------
    // 限流
    // ------------------------------------------------------------------

    private synchronized boolean allow(LinkedList<Long> timestamps, int limitPerMinute) {
        long now = System.currentTimeMillis();
        while (!timestamps.isEmpty() && now - timestamps.peekFirst() > 60000) {
            timestamps.pollFirst();
        }
        if (timestamps.size() >= limitPerMinute) {
            return false;
        }
        timestamps.addLast(now);
        return true;
    }

    // ------------------------------------------------------------------
    // 结果存储
    // ------------------------------------------------------------------

    private void store(DiagnoseResult result) {
        resultsById.put(result.getId(), result);
        recentResults.addFirst(result);
        diagnoseCount.incrementAndGet();
        while (recentResults.size() > properties.getMaxResults()) {
            DiagnoseResult evicted = recentResults.pollLast();
            if (evicted != null) {
                resultsById.remove(evicted.getId());
            }
        }
    }

    private DiagnoseResult failed(String message) {
        return DiagnoseResult.builder()
                .id(newTraceId())
                .reason(REASON_MANUAL)
                .command("")
                .state("FAILED")
                .summary(message)
                .createdAt(System.currentTimeMillis())
                .build();
    }

    /**
     * 自动定位失败时也写入诊断列表，便于 UI 直观看到触发原因
     */
    private DiagnoseResult storeFailed(String message, String traceId, String reason,
                                       String serviceName, String instanceId) {
        DiagnoseResult result = DiagnoseResult.builder()
                .id(newTraceId())
                .reason(reason == null ? REASON_MANUAL : reason)
                .serviceName(serviceName)
                .instanceId(instanceId)
                .traceId(traceId)
                .command("")
                .state("FAILED")
                .summary(message)
                .createdAt(System.currentTimeMillis())
                .build();
        store(result);
        return result;
    }

    private String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    // ------------------------------------------------------------------
    // 摘要生成
    // ------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private String summarize(String command, List<Map<String, Object>> results) {
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> r : results) {
            try {
                String type = String.valueOf(r.getOrDefault("type", ""));
                if ("status".equals(type)) continue;
                if ("enhancer".equals(type)) {
                    Object effect = r.get("effect");
                    sb.append("[enhance] ").append(effect).append('\n');
                    continue;
                }
                if ("trace".equals(type)) {
                    Object root = r.get("root");
                    sb.append("[trace] 方法耗时分布:\n");
                    appendTraceTree(sb, root, 1);
                    continue;
                }
                if ("line".equals(type)) {
                    sb.append(String.format("[line] ts=%s class=%s method=%s line=%s cost=%sms\n    value=%s\n",
                            r.get("ts"), r.get("className"), r.get("methodName"),
                            r.get("lineNumber"), r.get("cost"), r.get("value")));
                    continue;
                }
                if ("watch".equals(type)) {
                    sb.append(String.format("[watch] ts=%s class=%s method=%s cost=%sms\n    value=%s\n",
                            r.get("ts"), r.get("className"), r.get("methodName"),
                            r.get("cost"), r.get("value")));
                    continue;
                }
                if ("stack".equals(type)) {
                    Object stack = r.get("stackTrace");
                    if (stack instanceof List) {
                        List<Object> frames = (List<Object>) stack;
                        int show = Math.min(frames.size(), 8);
                        sb.append(String.format("[stack] thread=%s (%s)\n", r.get("threadName"), r.get("threadId")));
                        for (int i = 0; i < show; i++) {
                            sb.append("    ").append(frames.get(i)).append('\n');
                        }
                        if (frames.size() > show) {
                            sb.append("    ... 共 ").append(frames.size()).append(" 帧\n");
                        }
                    }
                    continue;
                }
                // 其它类型（version/session/thread 等）
                String s = r.toString();
                if (s.length() > 300) s = s.substring(0, 300) + "...";
                sb.append('[').append(type).append("] ").append(s).append('\n');
            } catch (Exception e) {
                sb.append("[parse-error] ").append(e.getMessage()).append('\n');
            }
        }
        String summary = sb.toString().trim();
        return summary.isEmpty() ? "命令已执行（无匹配输出）" : summary;
    }

    @SuppressWarnings("unchecked")
    private void appendTraceTree(StringBuilder sb, Object node, int depth) {
        if (!(node instanceof Map)) return;
        Map<String, Object> m = (Map<String, Object>) node;
        Object className = m.get("className");
        Object methodName = m.get("methodName");
        Object cost = m.get("cost");
        Object lineNumber = m.get("lineNumber");
        Object times = m.get("times");
        if (className != null && methodName != null) {
            sb.append(String.format("%s%s.%s: cost=%s us, times=%s, line=%s\n",
                    repeat("  ", depth), className, methodName, cost, times, lineNumber));
        }
        Object children = m.get("children");
        if (children instanceof List) {
            for (Object child : (List<Object>) children) {
                appendTraceTree(sb, child, depth + 1);
            }
        }
    }

    private boolean hasCapturedData(List<Map<String, Object>> results) {
        if (results == null) return false;
        for (Map<String, Object> r : results) {
            String type = String.valueOf(r.getOrDefault("type", ""));
            if ("trace".equals(type) || "watch".equals(type) || "stack".equals(type) || "line".equals(type)) {
                return true;
            }
        }
        return false;
    }

    private String buildFailureSummary(ArthasExecResult exec) {
        StringBuilder sb = new StringBuilder();
        sb.append(exec.isTimeExpired() ? "命令执行超时" : "命令执行失败");
        sb.append(" (state=").append(exec.getState()).append(", code=").append(exec.getStatusCode()).append(')');
        for (Map<String, Object> r : exec.getResults()) {
            Object msg = r.get("message");
            if (msg != null) {
                String m = String.valueOf(msg);
                if (m.contains("No class or method is affected")) {
                    sb.append("\n目标类/方法未生效：可能是该服务未挂载 Arthas，或类未加载/方法不匹配。")
                      .append("\n请确认 apm.diagnose.targets 已将服务名映射到其自身 Arthas Http API，")
                      .append("且命令中的类.方法与实际类一致（可用 sm 命令核对）。");
                    continue;
                }
                sb.append('\n').append(m);
            }
        }
        return sb.toString();
    }

    private String repeat(String s, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(s);
        return sb.toString();
    }
}
