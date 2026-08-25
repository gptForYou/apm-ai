package com.apm.server.storage.opensearch;

import com.apm.common.model.SpanDTO;
import com.apm.common.model.TraceDTO;
import com.apm.server.storage.spi.TraceStorage;
import org.opensearch.client.json.JsonData;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.Script;
import org.opensearch.client.opensearch._types.OpenSearchException;
import org.opensearch.client.opensearch._types.Refresh;
import org.opensearch.client.opensearch._types.SortOrder;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch.core.BulkRequest;
import org.opensearch.client.opensearch.core.BulkResponse;
import org.opensearch.client.opensearch.core.CountRequest;
import org.opensearch.client.opensearch.core.SearchRequest;
import org.opensearch.client.opensearch.core.SearchResponse;
import org.opensearch.client.opensearch.core.bulk.BulkOperation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenSearch Trace 存储。
 * <p>
 * 索引 {@code apm-trace} 同时存放两类文档（以 doc_type 区分）：
 * <ul>
 *   <li>span：每个 Span 一条扁平文档（支撑拓扑/数据库监控/链路详情重建）</li>
 *   <li>trace：每个 Trace 一条聚合文档（start/end/duration/error/endpoint，列表/计数直接命中）</li>
 * </ul>
 * 写入按批到达（SpanEventHandler 每批可能含多条 Trace、同一 Trace 可能跨批），
 * trace 聚合文档通过 painless 脚本做 min/max/or 合并，跨批幂等正确。
 */
public class OpenSearchTraceStorage implements TraceStorage {

    private static final Logger logger = LoggerFactory.getLogger(OpenSearchTraceStorage.class);

    private static final String TRACE_MERGE_SCRIPT =
            "long minS = (long) params.minStart;"
                    + "long maxE = (long) params.maxEnd;"
                    + "boolean err = params.error != null && (boolean) params.error;"
                    + "String ep = params.endpoint == null || ((String) params.endpoint).isEmpty()"
                    + "        ? null : (String) params.endpoint;"
                    + "if (ctx._source.containsKey('start_time')) {"
                    + "  long os = (long) ctx._source.start_time;"
                    + "  long oe = (long) ctx._source.end_time;"
                    + "  minS = minS < os ? minS : os;"
                    + "  maxE = maxE > oe ? maxE : oe;"
                    + "  if ((boolean) ctx._source.error) { err = true; }"
                    + "  if (ep == null && ctx._source.endpoint != null) { ep = (String) ctx._source.endpoint; }"
                    + "}"
                    + "ctx._source.start_time = minS;"
                    + "ctx._source.end_time = maxE;"
                    + "ctx._source.duration = maxE - minS;"
                    + "ctx._source.error = err;"
                    + "ctx._source.endpoint = ep;"
                    + "ctx._source.span_count = (long) ctx._source.span_count + (long) params.spanCount;";

    private final OpenSearchClient client;
    private final OpenSearchProperties props;
    private final OpenSearchSupport support;

    public OpenSearchTraceStorage(OpenSearchClient client, OpenSearchProperties props, OpenSearchSupport support) {
        this.client = client;
        this.props = props;
        this.support = support;
    }

    // ------------------------------------------------------------------
    // 写入
    // ------------------------------------------------------------------

    @Override
    public void saveSpans(String serviceName, String serviceInstance, List<SpanDTO> spans) {
        if (spans == null || spans.isEmpty()) {
            return;
        }
        String index = props.traceIndex();
        Map<String, List<SpanDTO>> byTrace = new LinkedHashMap<>();
        List<BulkOperation> ops = new ArrayList<>();
        for (SpanDTO s : spans) {
            if ((serviceName != null && !serviceName.isEmpty())
                    && (s.getServiceName() == null || s.getServiceName().isEmpty())) {
                s.setServiceName(serviceName);
            }
            byTrace.computeIfAbsent(s.getTraceId() == null ? "" : s.getTraceId(), k -> new ArrayList<>()).add(s);
            String spanId = s.getTraceId() + "|" + s.getSpanId();
            Map<String, Object> doc = support.spanToDoc(s);
            ops.add(BulkOperation.of(o -> o.index(io -> io.index(index).id(spanId).document(doc))));
        }
        for (Map.Entry<String, List<SpanDTO>> e : byTrace.entrySet()) {
            Map<String, Object> agg = aggregate(e.getValue(), serviceName, serviceInstance);
            Script mergeScript = Script.of(sc -> sc.inline(i -> i
                    .lang("painless")
                    .source(TRACE_MERGE_SCRIPT)
                    .params(mergeParams(agg))));
            ops.add(BulkOperation.of(o -> o.update(u -> u
                    .index(index)
                    .id(e.getKey())
                    .script(mergeScript)
                    .upsert(agg))));
        }
        try {
            BulkResponse resp = client.bulk(BulkRequest.of(b ->
                    b.refresh(Refresh.WaitFor).operations(ops)));
            if (resp.errors()) {
                int failCount = 0;
                for (org.opensearch.client.opensearch.core.bulk.BulkResponseItem item : resp.items()) {
                    if (item.error() != null) {
                        failCount++;
                        if (failCount <= 3) {
                            logger.warn("[OpenSearch] saveSpans item error: id={}, status={}, reason={}",
                                    item.id(), item.status(),
                                    item.error().reason() != null ? item.error().reason() : "unknown");
                        }
                    }
                }
                logger.warn("[OpenSearch] saveSpans 失败项={}/{}", failCount, resp.items().size());
            }
        } catch (Exception ex) {
            logger.error("[OpenSearch] saveSpans 失败: {}", String.valueOf(ex.getMessage()));
        }
    }

    private Map<String, Object> aggregate(List<SpanDTO> spans, String serviceName, String serviceInstance) {
        long minS = Long.MAX_VALUE;
        long maxE = 0;
        boolean err = false;
        String endpoint = null;
        for (SpanDTO s : spans) {
            minS = Math.min(minS, s.getStartTime());
            maxE = Math.max(maxE, s.getEndTime());
            if (s.isError()) {
                err = true;
            }
            if (endpoint == null && "ENTRY".equalsIgnoreCase(s.getSpanType())) {
                endpoint = s.getOperationName();
            }
        }
        long start = minS == Long.MAX_VALUE ? 0 : minS;
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("doc_type", OpenSearchSupport.DOC_TYPE_TRACE);
        doc.put("trace_id", spans.get(0).getTraceId());
        doc.put("service_name", serviceName);
        doc.put("service_instance", serviceInstance);
        doc.put("start_time", start);
        doc.put("end_time", maxE);
        doc.put("duration", Math.max(0, maxE - start));
        doc.put("error", err);
        doc.put("endpoint", endpoint);
        doc.put("span_count", spans.size());
        return doc;
    }

    private Map<String, JsonData> mergeParams(Map<String, Object> agg) {
        Map<String, JsonData> p = new HashMap<>();
        p.put("minStart", JsonData.of(agg.get("start_time")));
        p.put("maxEnd", JsonData.of(agg.get("end_time")));
        p.put("error", JsonData.of(agg.get("error")));
        p.put("endpoint", agg.get("endpoint") == null
                ? JsonData.of("") : JsonData.of(String.valueOf(agg.get("endpoint"))));
        p.put("spanCount", JsonData.of(agg.get("span_count")));
        return p;
    }

    // ------------------------------------------------------------------
    // 查询
    // ------------------------------------------------------------------

    @Override
    public List<TraceDTO> queryTraces(String serviceName, long startTime, long endTime, int limit, int offset) {
        return queryTraces(serviceName, startTime, endTime, limit, offset, null);
    }

    @Override
    public List<TraceDTO> queryTraces(String serviceName, long startTime, long endTime, int limit, int offset,
                                      String traceIdFilter) {
        return doQuery(serviceName, startTime, endTime,
                traceIdFilter, null, null, 0, 0, "startTime", "desc", offset, limit);
    }

    @Override
    public List<TraceDTO> queryAllTraces(long startTime, long endTime, int limit, int offset, String traceIdFilter) {
        return doQuery(null, startTime, endTime, traceIdFilter, null, null, 0, 0, "startTime", "desc", offset, limit);
    }

    @Override
    public List<TraceDTO> queryTraces(String serviceName, long startTime, long endTime, int limit, int offset,
                                      String traceIdFilter, String endpointFilter, Boolean errorFilter,
                                      long minDuration, long maxDuration, String sortField, String sortOrder) {
        return doQuery(serviceName, startTime, endTime,
                traceIdFilter, endpointFilter, errorFilter, minDuration, maxDuration, sortField, sortOrder, offset, limit);
    }

    @Override
    public List<TraceDTO> queryAllTraces(long startTime, long endTime, int limit, int offset, String traceIdFilter,
                                         String endpointFilter, Boolean errorFilter,
                                         long minDuration, long maxDuration, String sortField, String sortOrder) {
        return doQuery(null, startTime, endTime,
                traceIdFilter, endpointFilter, errorFilter, minDuration, maxDuration, sortField, sortOrder, offset, limit);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private List<TraceDTO> doQuery(String serviceName, long startTime, long endTime,
                                   String traceIdFilter, String endpointFilter, Boolean errorFilter,
                                   long minDuration, long maxDuration, String sortField, String sortOrder,
                                   int offset, int limit) {
        Query query = buildTraceQuery(serviceName, startTime, endTime,
                traceIdFilter, endpointFilter, errorFilter, minDuration, maxDuration);
        List<TraceDTO> result = new ArrayList<>();
        try {
            SearchRequest.Builder req = new SearchRequest.Builder();
            req.index(props.traceIndex()).query(query)
                    .size(Math.min(Math.max(limit, 1), props.getMaxResultWindow()))
                    .from(Math.max(offset, 0));
            String field = "duration".equalsIgnoreCase(sortField) ? "duration" : "start_time";
            SortOrder order = "asc".equalsIgnoreCase(sortOrder) ? SortOrder.Asc : SortOrder.Desc;
            req.sort(so -> so.field(f -> f.field(field).order(order)));

            SearchResponse<Map> resp = client.search(req.build(), Map.class);
            for (org.opensearch.client.opensearch.core.search.Hit<Map> h : resp.hits().hits()) {
                Map<String, Object> src = h.source() == null
                        ? Collections.<String, Object>emptyMap() : h.source();
                result.add(TraceDTO.builder()
                        .traceId(str(src.get("trace_id")))
                        .serviceName(str(src.get("service_name")))
                        .endpoint(str(src.get("endpoint")))
                        .startTime(longNum(src.get("start_time")))
                        .duration(longNum(src.get("duration")))
                        .error("true".equalsIgnoreCase(str(src.get("error"))))
                        .build());
            }
        } catch (OpenSearchException e) {
            if (!support.isIndexNotFound(e)) {
                logger.warn("[OpenSearch] queryTraces 失败: {}", String.valueOf(e.getMessage()));
            }
        } catch (Exception e) {
            logger.warn("[OpenSearch] queryTraces 异常: {}", String.valueOf(e.getMessage()));
        }
        return result;
    }

    private Query buildTraceQuery(String serviceName, long startTime, long endTime,
                                  String traceIdFilter, String endpointFilter, Boolean errorFilter,
                                  long minDuration, long maxDuration) {
        List<Query> must = new ArrayList<>();
        must.add(Query.of(q -> q.term(t -> t.field("doc_type")
                .value(FieldValue.of(OpenSearchSupport.DOC_TYPE_TRACE)))));
        must.add(Query.of(q -> q.range(r -> r.field("start_time")
                .gte(org.opensearch.client.json.JsonData.of(startTime))
                .lte(org.opensearch.client.json.JsonData.of(endTime)))));
        if (serviceName != null && !serviceName.trim().isEmpty()) {
            must.add(Query.of(q -> q.term(t -> t.field("service_name")
                    .value(FieldValue.of(serviceName.trim())))));
        }
        if (traceIdFilter != null && !traceIdFilter.trim().isEmpty()) {
            must.add(Query.of(q -> q.wildcard(w -> w.field("trace_id")
                    .value("*" + traceIdFilter.trim() + "*"))));
        }
        if (endpointFilter != null && !endpointFilter.trim().isEmpty()) {
            must.add(Query.of(q -> q.wildcard(w -> w.field("endpoint")
                    .value("*" + endpointFilter.trim() + "*"))));
        }
        if (errorFilter != null) {
            must.add(Query.of(q -> q.term(t -> t.field("error")
                    .value(FieldValue.of(errorFilter)))));
        }
        if (minDuration > 0 || maxDuration > 0) {
            final long mn = minDuration;
            final long mx = maxDuration;
            must.add(Query.of(q -> q.range(r -> {
                if (mn > 0) {
                    r.field("duration").gte(org.opensearch.client.json.JsonData.of(mn));
                }
                if (mx > 0) {
                    r.field("duration").lte(org.opensearch.client.json.JsonData.of(mx));
                }
                return r;
            })));
        }
        return Query.of(q -> q.bool(b -> b.must(must)));
    }

    @Override
    public long countTraces(String serviceName, long startTime, long endTime,
                            String traceIdFilter, String endpointFilter, Boolean errorFilter,
                            long minDuration, long maxDuration) {
        Query query = buildTraceQuery(serviceName, startTime, endTime,
                traceIdFilter, endpointFilter, errorFilter, minDuration, maxDuration);
        try {
            return client.count(CountRequest.of(c -> c.index(props.traceIndex()).query(query))).count();
        } catch (OpenSearchException e) {
            if (!support.isIndexNotFound(e)) {
                logger.warn("[OpenSearch] countTraces 失败: {}", String.valueOf(e.getMessage()));
            }
        } catch (Exception e) {
            logger.warn("[OpenSearch] countTraces 异常: {}", String.valueOf(e.getMessage()));
        }
        return 0;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Override
    public TraceDTO getTrace(String traceId) {
        List<SpanDTO> spans = new ArrayList<>();
        String serviceName = null;
        String serviceInstance = null;
        try {
            SearchRequest.Builder req = new SearchRequest.Builder();
            req.index(props.traceIndex())
                    .query(Query.of(q -> q.bool(b -> b.must(
                            Query.of(qt -> qt.term(t -> t.field("doc_type")
                                    .value(FieldValue.of(OpenSearchSupport.DOC_TYPE_SPAN)))),
                            Query.of(qt -> qt.term(t -> t.field("trace_id").value(FieldValue.of(traceId))))))))
                    .size(10000)
                    .sort(so -> so.field(f -> f.field("start_time").order(SortOrder.Asc)));
            SearchResponse<Map> resp = client.search(req.build(), Map.class);
            for (org.opensearch.client.opensearch.core.search.Hit<Map> h : resp.hits().hits()) {
                SpanDTO span = support.docToSpan(h.source());
                if (span != null) {
                    spans.add(span);
                }
            }
            if (spans.isEmpty()) {
                return null;
            }
            // 子 span（DATABASE/LOCAL）等可能不带 service_name，改从 trace 文档兜底取服务标识
            SearchRequest.Builder trReq = new SearchRequest.Builder();
            trReq.index(props.traceIndex())
                    .query(Query.of(q -> q.bool(b -> b.must(
                            Query.of(qt -> qt.term(t -> t.field("doc_type")
                                    .value(FieldValue.of(OpenSearchSupport.DOC_TYPE_TRACE)))),
                            Query.of(qt -> qt.term(t -> t.field("trace_id").value(FieldValue.of(traceId))))))))
                    .size(1);
            SearchResponse<Map> trResp = client.search(trReq.build(), Map.class);
            for (org.opensearch.client.opensearch.core.search.Hit<Map> h : trResp.hits().hits()) {
                Map<String, Object> src = h.source();
                if (src != null && serviceName == null) {
                    serviceName = str(src.get("service_name"));
                }
                if (src != null && serviceInstance == null) {
                    serviceInstance = str(src.get("service_instance"));
                }
            }
        } catch (OpenSearchException e) {
            if (!support.isIndexNotFound(e)) {
                logger.warn("[OpenSearch] getTrace 失败: {}", String.valueOf(e.getMessage()));
            }
        } catch (Exception e) {
            logger.warn("[OpenSearch] getTrace 异常: {}", String.valueOf(e.getMessage()));
        }
        if (spans.isEmpty()) {
            return null;
        }
        long minS = Long.MAX_VALUE;
        long maxE = 0;
        boolean err = false;
        for (SpanDTO s : spans) {
            minS = Math.min(minS, s.getStartTime());
            maxE = Math.max(maxE, s.getEndTime());
            if (s.isError()) {
                err = true;
            }
        }
        long start = minS == Long.MAX_VALUE ? 0 : minS;
        return TraceDTO.builder()
                .traceId(traceId)
                .serviceName(serviceName)
                .serviceInstance(serviceInstance)
                .startTime(start)
                .duration(Math.max(0, maxE - start))
                .error(err)
                .spans(orderByTree(spans))
                .build();
    }

	private List<SpanDTO> orderByTree(List<SpanDTO> spans) {
        Map<String, SpanDTO> byId = new HashMap<>();
        Map<String, List<SpanDTO>> byParent = new HashMap<>();
        for (SpanDTO s : spans) {
            byId.put(s.getSpanId(), s);
            byParent.computeIfAbsent(s.getParentSpanId() == null ? "" : s.getParentSpanId(),
                    k -> new ArrayList<>()).add(s);
        }
        List<SpanDTO> roots = new ArrayList<>();
        for (SpanDTO s : spans) {
            String pid = s.getParentSpanId();
            if (pid == null || pid.isEmpty() || !byId.containsKey(pid)) {
                roots.add(s);
            }
        }
        roots.sort(Comparator.comparingLong(SpanDTO::getStartTime));
        List<SpanDTO> result = new ArrayList<>();
        dfsAppend(roots, byParent, result);
        return result;
    }

    private void dfsAppend(List<SpanDTO> parents, Map<String, List<SpanDTO>> byParent, List<SpanDTO> result) {
        for (SpanDTO parent : parents) {
            result.add(parent);
            List<SpanDTO> children = byParent.getOrDefault(parent.getSpanId(), Collections.<SpanDTO>emptyList());
            children.sort(Comparator.comparingLong(SpanDTO::getStartTime));
            dfsAppend(children, byParent, result);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Override
    public List<SpanDTO> queryExitSpans(long startTime) {
        List<SpanDTO> spans = new ArrayList<>();
        try {
            List<Query> must = new ArrayList<>();
            must.add(Query.of(q -> q.term(t -> t.field("doc_type")
                    .value(FieldValue.of(OpenSearchSupport.DOC_TYPE_SPAN)))));
            must.add(Query.of(q -> q.term(t -> t.field("span_type").value(FieldValue.of("EXIT")))));
            must.add(Query.of(q -> q.range(r -> r.field("start_time")
                    .gte(org.opensearch.client.json.JsonData.of(startTime)))));
            SearchRequest.Builder req = new SearchRequest.Builder();
            req.index(props.traceIndex())
                    .query(Query.of(q -> q.bool(b -> b.must(must))))
                    .size(props.getMaxResultWindow())
                    .sort(so -> so.field(f -> f.field("start_time").order(SortOrder.Desc)));
            SearchResponse<Map> resp = client.search(req.build(), Map.class);
            for (org.opensearch.client.opensearch.core.search.Hit<Map> h : resp.hits().hits()) {
                SpanDTO span = support.docToSpan(h.source());
                if (span != null && "EXIT".equalsIgnoreCase(span.getSpanType())) {
                    spans.add(span);
                }
            }
        } catch (OpenSearchException e) {
            if (!support.isIndexNotFound(e)) {
                logger.warn("[OpenSearch] queryExitSpans 失败: {}", String.valueOf(e.getMessage()));
            }
        } catch (Exception e) {
            logger.warn("[OpenSearch] queryExitSpans 异常: {}", String.valueOf(e.getMessage()));
        }
        return spans;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Override
    public List<SpanDTO> queryDatabaseSpans(long startTime, long endTime, String serviceName, int limit) {
        List<SpanDTO> spans = new ArrayList<>();
        try {
            List<Query> must = new ArrayList<>();
            must.add(Query.of(q -> q.term(t -> t.field("doc_type")
                    .value(FieldValue.of(OpenSearchSupport.DOC_TYPE_SPAN)))));
            must.add(Query.of(q -> q.term(t -> t.field("span_layer").value(FieldValue.of("DATABASE")))));
            must.add(Query.of(q -> q.range(r -> r.field("start_time")
                    .gte(org.opensearch.client.json.JsonData.of(startTime))
                    .lte(org.opensearch.client.json.JsonData.of(endTime)))));
            if (serviceName != null && !serviceName.trim().isEmpty()) {
                must.add(Query.of(q -> q.term(t -> t.field("service_name")
                        .value(FieldValue.of(serviceName.trim())))));
            }
            SearchRequest.Builder req = new SearchRequest.Builder();
            req.index(props.traceIndex())
                    .query(Query.of(q -> q.bool(b -> b.must(must))))
                    .size(Math.min(Math.max(limit, 1), props.getMaxResultWindow()))
                    .sort(so -> so.field(f -> f.field("start_time").order(SortOrder.Desc)));
            SearchResponse<Map> resp = client.search(req.build(), Map.class);
            for (org.opensearch.client.opensearch.core.search.Hit<Map> h : resp.hits().hits()) {
                SpanDTO span = support.docToSpan(h.source());
                if (span != null && "DATABASE".equalsIgnoreCase(span.getSpanLayer())) {
                    spans.add(span);
                }
            }
        } catch (OpenSearchException e) {
            if (!support.isIndexNotFound(e)) {
                logger.warn("[OpenSearch] queryDatabaseSpans 失败: {}", String.valueOf(e.getMessage()));
            }
        } catch (Exception e) {
            logger.warn("[OpenSearch] queryDatabaseSpans 异常: {}", String.valueOf(e.getMessage()));
        }
        return spans;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Override
    public List<String> queryServiceNames(long startTime) {
        List<String> names = new ArrayList<>();
        try {
            List<Query> must = new ArrayList<>();
            must.add(Query.of(q -> q.term(t -> t.field("doc_type")
                    .value(FieldValue.of(OpenSearchSupport.DOC_TYPE_SPAN)))));
            must.add(Query.of(q -> q.term(t -> t.field("span_type").value(FieldValue.of("ENTRY")))));
            must.add(Query.of(q -> q.range(r -> r.field("start_time")
                    .gte(org.opensearch.client.json.JsonData.of(startTime)))));
            SearchRequest.Builder req = new SearchRequest.Builder();
            req.index(props.traceIndex())
                    .query(Query.of(q -> q.bool(b -> b.must(must))))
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
                logger.warn("[OpenSearch] queryServiceNames 失败: {}", String.valueOf(e.getMessage()));
            }
        } catch (Exception e) {
            logger.warn("[OpenSearch] queryServiceNames 异常: {}", String.valueOf(e.getMessage()));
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
                    .index(props.traceIndex())
                    .query(q -> q.range(r -> r
                            .field("start_time")
                            .lt(org.opensearch.client.json.JsonData.of(cutoffTime)))));
            logger.info("[OpenSearch] TTL trace cleanup done, cutoff={}", cutoffTime);
        } catch (Exception e) {
            logger.warn("[OpenSearch] TTL trace cleanup failed: {}", String.valueOf(e.getMessage()));
        }
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private long longNum(Object o) {
        if (o == null) return 0L;
        if (o instanceof Number) return ((Number) o).longValue();
        return Long.parseLong(String.valueOf(o));
    }
}