package com.apm.server.topology;

import com.apm.common.model.EdgeDTO;
import com.apm.common.model.NodeDTO;
import com.apm.common.model.SpanDTO;
import com.apm.common.model.TopologyDTO;
import com.apm.server.storage.spi.TraceStorage;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 拓扑分析器 —— 从 Span 数据推导服务拓扑图
 *
 * 推导策略：
 * 1. EXIT span 的 service_name → 源节点
 * 2. EXIT span 的 peer → 目标节点（虚拟节点）
 * 3. 根据 span_layer 推断虚拟节点类型
 * 4. 相同 source-target 的边聚合（CPM、延迟、错误率）
 */
@Component
public class TopologyAnalyzer {

    @Resource
    private TraceStorage traceStorage;

    private static final int DEFAULT_MINUTES = 60;

    public TopologyDTO buildTopology(long durationMs) {
        long startTime = System.currentTimeMillis() - durationMs;

        List<SpanDTO> exitSpans = traceStorage.queryExitSpans(startTime);
        List<String> serviceNames = traceStorage.queryServiceNames(startTime);

        TopologyGraph graph = new TopologyGraph();

        for (String name : serviceNames) {
            if (name != null && !name.isEmpty()) {
                graph.addRealNode(name);
            }
        }

        for (SpanDTO span : exitSpans) {
            String sourceId = span.getServiceName();
            String targetId = resolveTarget(span);

            if (sourceId == null || sourceId.isEmpty() || targetId == null || targetId.isEmpty()) {
                continue;
            }

            graph.addNode(sourceId, sourceId, inferNodeType(span.getSpanLayer(), true), true);
            graph.addNode(targetId, targetId, inferNodeType(span.getSpanLayer(), false), false);

            long latency = span.getEndTime() - span.getStartTime();
            graph.addEdge(sourceId, targetId, latency, span.isError());
        }

        return graph.toTopologyDTO();
    }

    public TopologyDTO buildTopology() {
        return buildTopology(DEFAULT_MINUTES * 60 * 1000L);
    }

    private String resolveTarget(SpanDTO span) {
        if (span.getPeer() != null && !span.getPeer().isEmpty()) {
            return span.getPeer();
        }
        return span.getServiceName();
    }

    private String inferNodeType(String spanLayer, boolean isSource) {
        if (spanLayer == null) {
            return isSource ? "SERVICE" : "UNKNOWN";
        }
        switch (spanLayer) {
            case "DATABASE":
                return "DATABASE";
            case "HTTP":
                return "HTTP";
            case "RPC":
                return "RPC";
            case "MQ":
                return "MQ";
            case "CACHE":
                return "CACHE";
            default:
                return isSource ? "SERVICE" : "UNKNOWN";
        }
    }

    private static class TopologyGraph {
        private final Map<String, NodeDTO> nodes = new LinkedHashMap<>();
        private final Map<String, EdgeAccumulator> edges = new LinkedHashMap<>();

        void addRealNode(String serviceName) {
            if (!nodes.containsKey(serviceName)) {
                nodes.put(serviceName, new NodeDTO(serviceName, serviceName, "SERVICE", true, 0));
            }
            nodes.get(serviceName).setReal(true);
        }

        void addNode(String id, String name, String type, boolean isReal) {
            NodeDTO node = nodes.get(id);
            if (node == null) {
                node = new NodeDTO(id, name, type, isReal, 0);
                nodes.put(id, node);
            }
            if (isReal) {
                node.setReal(true);
            }
        }

        void addEdge(String source, String target, long latency, boolean isError) {
            String key = source + "->" + target;
            EdgeAccumulator acc = edges.get(key);
            if (acc == null) {
                acc = new EdgeAccumulator(source, target);
                edges.put(key, acc);
            }
            acc.add(latency, isError);
            NodeDTO srcNode = nodes.get(source);
            if (srcNode != null) {
                srcNode.setCpm(srcNode.getCpm() + 1);
            }
        }

        TopologyDTO toTopologyDTO() {
            List<EdgeDTO> edgeList = new ArrayList<>();
            for (EdgeAccumulator acc : edges.values()) {
                edgeList.add(acc.toEdgeDTO());
            }
            return new TopologyDTO(new ArrayList<>(nodes.values()), edgeList);
        }
    }

    private static class EdgeAccumulator {
        private final String source;
        private final String target;
        private long count;
        private long totalLatency;
        private long errorCount;

        EdgeAccumulator(String source, String target) {
            this.source = source;
            this.target = target;
        }

        void add(long latency, boolean isError) {
            count++;
            totalLatency += latency;
            if (isError) {
                errorCount++;
            }
        }

        EdgeDTO toEdgeDTO() {
            double avgLatency = count > 0 ? (double) totalLatency / count : 0;
            double errorRate = count > 0 ? (double) errorCount / count : 0;
            return new EdgeDTO(source, target, count, avgLatency, errorRate);
        }
    }
}
