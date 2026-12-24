package com.apm.server.topology;

import com.apm.common.model.EdgeDTO;
import com.apm.common.model.NodeDTO;
import com.apm.common.model.SpanDTO;
import com.apm.common.model.TopologyDTO;
import com.apm.server.storage.spi.TraceStorage;
import org.springframework.stereotype.Component;

import jakarta.annotation.Resource;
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
 * 5. 节点级指标（cpm、平均延迟、错误率）按涉及该节点的调用汇总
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

            String targetName = resolveTargetName(span, targetId);
            graph.addNode(sourceId, sourceId, inferNodeType(span, true), true);
            graph.addNode(targetId, targetName, inferNodeType(span, false), false);

            long latency = span.getEndTime() - span.getStartTime();
            graph.addEdge(sourceId, targetId, latency, span.isError());
            graph.addNodeMetric(sourceId, latency, span.isError());
            graph.addNodeMetric(targetId, latency, span.isError());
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

    /**
     * 目标节点的展示名：优先用 db.instance 标签（数据库实例名），否则用 peer。
     */
    private String resolveTargetName(SpanDTO span, String peer) {
        if (span.getTags() != null && span.getTags().containsKey("db.instance")) {
            String instance = span.getTags().get("db.instance");
            if (instance != null && !instance.isEmpty()) {
                return instance;
            }
        }
        return peer;
    }

    private String inferNodeType(SpanDTO span, boolean isSource) {
        String spanLayer = span.getSpanLayer();
        if (spanLayer == null) {
            return isSource ? "SERVICE" : "UNKNOWN";
        }
        switch (spanLayer) {
            case "DATABASE":
                // 数据库节点类型使用 db.type 标签（mysql/oracle/h2 等），统一大写展示
                if (!isSource && span.getTags() != null) {
                    String dbType = span.getTags().get("db.type");
                    if (dbType != null && !dbType.isEmpty()) {
                        return dbType.toUpperCase();
                    }
                }
                return "DATABASE";
            case "HTTP":
                return "HTTP";
            case "RPC":
                return "RPC";
            case "MQ":
                return "MQ";
            case "CACHE":
                // 缓存节点类型使用 db.type 标签（redis 等），统一大写展示
                if (!isSource && span.getTags() != null) {
                    String dbType = span.getTags().get("db.type");
                    if (dbType != null && !dbType.isEmpty()) {
                        return dbType.toUpperCase();
                    }
                }
                return "CACHE";
            default:
                return isSource ? "SERVICE" : "UNKNOWN";
        }
    }

    private static class TopologyGraph {
        private final Map<String, NodeDTO> nodes = new LinkedHashMap<>();
        private final Map<String, EdgeAccumulator> edges = new LinkedHashMap<>();
        private final Map<String, NodeMetric> nodeMetrics = new LinkedHashMap<>();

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
            } else {
                // 数据库节点更新为更友好的展示名（节点类型可能是 mysql/oracle/h2 等）
                if (!node.isReal() && isDatabaseType(type)) {
                    node.setName(name);
                }
            }
            if (isReal) {
                node.setReal(true);
            }
        }

        private boolean isDatabaseType(String type) {
            if (type == null) return false;
            switch (type.toLowerCase()) {
                case "database":
                case "mysql":
                case "oracle":
                case "h2":
                case "postgresql":
                case "postgres":
                case "sqlserver":
                case "sqlite":
                case "mariadb":
                    return true;
                default:
                    return false;
            }
        }

        void addNodeMetric(String nodeId, long latency, boolean isError) {
            NodeMetric m = nodeMetrics.get(nodeId);
            if (m == null) {
                m = new NodeMetric();
                nodeMetrics.put(nodeId, m);
            }
            m.count++;
            m.totalLatency += latency;
            if (isError) {
                m.errorCount++;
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
        }

        TopologyDTO toTopologyDTO() {
            // 节点指标回填
            for (Map.Entry<String, NodeMetric> e : nodeMetrics.entrySet()) {
                NodeDTO node = nodes.get(e.getKey());
                if (node != null) {
                    NodeMetric m = e.getValue();
                    node.setCpm(m.count);
                    node.setAvgLatency(m.count > 0 ? (double) m.totalLatency / m.count : 0);
                    node.setErrorRate(m.count > 0 ? (double) m.errorCount / m.count : 0);
                }
            }

            List<EdgeDTO> edgeList = new ArrayList<>();
            for (EdgeAccumulator acc : edges.values()) {
                edgeList.add(acc.toEdgeDTO());
            }
            return new TopologyDTO(new ArrayList<>(nodes.values()), edgeList);
        }
    }

    private static class NodeMetric {
        long count;
        long totalLatency;
        long errorCount;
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
