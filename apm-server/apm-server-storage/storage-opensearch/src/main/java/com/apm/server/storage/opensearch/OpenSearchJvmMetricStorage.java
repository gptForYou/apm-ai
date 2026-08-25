package com.apm.server.storage.opensearch;

import com.apm.common.model.JvmMetricDTO;
import com.apm.server.storage.spi.JvmMetricStorage;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.OpenSearchException;
import org.opensearch.client.opensearch._types.SortOrder;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch.core.CountRequest;
import org.opensearch.client.opensearch.core.SearchRequest;
import org.opensearch.client.opensearch.core.SearchResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenSearch JVM 指标存储 —— 索引 {@code apm-metric}。
 */
public class OpenSearchJvmMetricStorage implements JvmMetricStorage {

    private static final Logger logger = LoggerFactory.getLogger(OpenSearchJvmMetricStorage.class);

    private final OpenSearchClient client;
    private final OpenSearchProperties props;
    private final OpenSearchSupport support;

    public OpenSearchJvmMetricStorage(OpenSearchClient client, OpenSearchProperties props, OpenSearchSupport support) {
        this.client = client;
        this.props = props;
        this.support = support;
    }

    @Override
    public void saveMetrics(List<JvmMetricDTO> metrics) {
        if (metrics == null || metrics.isEmpty()) {
            return;
        }
        List<Map<String, Object>> docs = new ArrayList<>();
        for (JvmMetricDTO m : metrics) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("service_name", m.getServiceName());
            doc.put("service_instance", m.getServiceInstance());
            doc.put("ts", m.getTimestamp());
            doc.put("name", m.getName());
            doc.put("value", m.getValue());
            if (m.getTags() != null && !m.getTags().isEmpty()) {
                doc.put("tags", new HashMap<>(m.getTags()));
            }
            docs.add(doc);
        }
        support.bulkIndex(props.metricIndex(), docs);
    }

    private Query buildMetricQuery(long startTime, long endTime, String serviceName, String name) {
        List<Query> must = new ArrayList<>();
        must.add(Query.of(q -> q.range(r -> r.field("ts")
                .gte(org.opensearch.client.json.JsonData.of(startTime))
                .lte(org.opensearch.client.json.JsonData.of(endTime)))));
        if (serviceName != null && !serviceName.trim().isEmpty()) {
            must.add(Query.of(q -> q.term(t -> t.field("service_name")
                    .value(FieldValue.of(serviceName.trim())))));
        }
        if (name != null && !name.trim().isEmpty()) {
            must.add(Query.of(q -> q.term(t -> t.field("name")
                    .value(FieldValue.of(name.trim())))));
        }
        return Query.of(q -> q.bool(b -> b.must(must)));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Override
    public List<JvmMetricDTO> queryMetrics(long startTime, long endTime, String serviceName, String name,
                                           int limit, int offset) {
        List<JvmMetricDTO> metrics = new ArrayList<>();
        try {
            Query query = buildMetricQuery(startTime, endTime, serviceName, name);
            SearchRequest.Builder req = new SearchRequest.Builder();
            req.index(props.metricIndex())
                    .query(query)
                    .size(Math.min(Math.max(limit, 1), props.getMaxResultWindow()))
                    .from(Math.max(offset, 0))
                    .sort(so -> so.field(f -> f.field("ts").order(SortOrder.Asc)));
            SearchResponse<Map> resp = client.search(req.build(), Map.class);
            for (org.opensearch.client.opensearch.core.search.Hit<Map> h : resp.hits().hits()) {
                Map<String, Object> src = h.source();
                if (src == null) {
                    continue;
                }
                JvmMetricDTO dto = new JvmMetricDTO();
                dto.setServiceName(str(src.get("service_name")));
                dto.setServiceInstance(str(src.get("service_instance")));
                dto.setTimestamp(longVal(src.get("ts")));
                dto.setName(str(src.get("name")));
                dto.setValue(doubleVal(src.get("value")));
                Object tags = src.get("tags");
                if (tags instanceof Map) {
                    Map<String, String> tagMap = new HashMap<>();
                    for (Map.Entry<?, ?> e : ((Map<?, ?>) tags).entrySet()) {
                        if (e.getKey() != null && e.getValue() != null) {
                            tagMap.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
                        }
                    }
                    dto.setTags(tagMap);
                }
                metrics.add(dto);
            }
        } catch (OpenSearchException e) {
            if (!support.isIndexNotFound(e)) {
                logger.warn("[OpenSearch] queryMetrics 失败: {}", String.valueOf(e.getMessage()));
            }
        } catch (Exception e) {
            logger.warn("[OpenSearch] queryMetrics 异常: {}", String.valueOf(e.getMessage()));
        }
        return metrics;
    }

    @Override
    public long countMetrics(long startTime, long endTime, String serviceName, String name) {
        try {
            Query query = buildMetricQuery(startTime, endTime, serviceName, name);
            return client.count(CountRequest.of(c ->
                    c.index(props.metricIndex()).query(query))).count();
        } catch (OpenSearchException e) {
            if (!support.isIndexNotFound(e)) {
                logger.warn("[OpenSearch] countMetrics 失败: {}", String.valueOf(e.getMessage()));
            }
        } catch (Exception e) {
            logger.warn("[OpenSearch] countMetrics 异常: {}", String.valueOf(e.getMessage()));
        }
        return 0;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Override
    public List<String> listServices() {
        List<String> names = new ArrayList<>();
        try {
            SearchRequest.Builder req = new SearchRequest.Builder();
            req.index(props.metricIndex())
                    .size(0)
                    .aggregations("services", a -> a.terms(t -> t.field("service_name").size(200)));
            SearchResponse<Map> resp = client.search(req.build(), Map.class);
            if (resp.aggregations() != null && resp.aggregations().get("services") != null) {
                for (org.opensearch.client.opensearch._types.aggregations.StringTermsBucket b :
                        resp.aggregations().get("services").sterms().buckets().array()) {
                    names.add(b.key());
                }
            }
        } catch (OpenSearchException e) {
            if (!support.isIndexNotFound(e)) {
                logger.warn("[OpenSearch] listServices 失败: {}", String.valueOf(e.getMessage()));
            }
        } catch (Exception e) {
            logger.warn("[OpenSearch] listServices 异常: {}", String.valueOf(e.getMessage()));
        }
        return names;
    }

    @Override
    public void init() {
        support.init();
    }

    @Override
    public void deleteBefore(long cutoffTime) {
        try {
            client.deleteByQuery(d -> d
                    .index(props.metricIndex())
                    .query(q -> q.range(r -> r
                            .field("ts")
                            .lt(org.opensearch.client.json.JsonData.of(cutoffTime)))));
            logger.info("[OpenSearch] TTL metric cleanup done, cutoff={}", cutoffTime);
        } catch (Exception e) {
            logger.warn("[OpenSearch] TTL metric cleanup failed: {}", String.valueOf(e.getMessage()));
        }
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static long longVal(Object o) {
        if (o == null) {
            return 0L;
        }
        if (o instanceof Number) {
            return ((Number) o).longValue();
        }
        return Long.parseLong(String.valueOf(o));
    }

    private static double doubleVal(Object o) {
        if (o == null) {
            return 0d;
        }
        if (o instanceof Number) {
            return ((Number) o).doubleValue();
        }
        return Double.parseDouble(String.valueOf(o));
    }
}
