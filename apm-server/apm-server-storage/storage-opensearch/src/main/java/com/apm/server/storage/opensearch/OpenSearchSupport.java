package com.apm.server.storage.opensearch;

import com.apm.common.model.LogDTO;
import com.apm.common.model.SpanDTO;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.OpenSearchException;
import org.opensearch.client.opensearch._types.Refresh;
import org.opensearch.client.opensearch.core.BulkRequest;
import org.opensearch.client.opensearch.core.BulkResponse;
import org.opensearch.client.opensearch.core.bulk.BulkOperation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenSearch 通用支撑 —— 索引/映射初始化、文档编解码、批量写入、查询错误兜底。
 */
public class OpenSearchSupport {

    private static final Logger logger = LoggerFactory.getLogger(OpenSearchSupport.class);

    public static final String DOC_TYPE_TRACE = "trace";
    public static final String DOC_TYPE_SPAN = "span";

    private final OpenSearchClient client;
    private final OpenSearchProperties props;

    public OpenSearchSupport(OpenSearchClient client, OpenSearchProperties props) {
        this.client = client;
        this.props = props;
    }

    public OpenSearchClient client() {
        return client;
    }

    // ------------------------------------------------------------------
    // 索引初始化
    // ------------------------------------------------------------------

    /** 幂等建索引/模板；失败仅告警，不阻断进程（OpenSearch 未就绪时后续写入会继续报错）。 */
    public void init() {
        try {
            ensureTraceIndex();
            ensureMetricIndex();
            ensureLogTemplate();
            String today = ymd(new Date());
            ensureLogIndex(props.logIndex(today));
            logger.info("[OpenSearch] storage init done, trace={}, metric={}, log={}",
                    props.traceIndex(), props.metricIndex(), props.logIndexPattern());
        } catch (Exception e) {
            logger.warn("[OpenSearch] 初始化失败（确认 OpenSearch 已启动且地址可访问）: {}", String.valueOf(e.getMessage()));
        }
    }

    public void ensureTraceIndex() throws Exception {
        if (!indexExists(props.traceIndex())) {
            client.indices().create(r -> r.index(props.traceIndex()).mappings(m -> m
                    .properties("doc_type", p -> p.keyword(v -> v))
                    .properties("trace_id", p -> p.keyword(v -> v))
                    .properties("span_id", p -> p.keyword(v -> v))
                    .properties("parent_span_id", p -> p.keyword(v -> v))
                    .properties("service_name", p -> p.keyword(v -> v))
                    .properties("service_instance", p -> p.keyword(v -> v))
                    .properties("operation_name", p -> p.text(t -> t.fields("raw", f -> f.keyword(v -> v))))
                    .properties("span_type", p -> p.keyword(v -> v))
                    .properties("span_layer", p -> p.keyword(v -> v))
                    .properties("start_time", p -> p.long_(v -> v))
                    .properties("end_time", p -> p.long_(v -> v))
                    .properties("duration", p -> p.long_(v -> v))
                    .properties("error", p -> p.boolean_(v -> v))
                    .properties("error_kind", p -> p.keyword(v -> v))
                    .properties("error_class", p -> p.keyword(v -> v))
                    .properties("error_message", p -> p.text(v -> v))
                    .properties("error_stack", p -> p.text(v -> v))
                    .properties("peer", p -> p.keyword(v -> v))
                    .properties("endpoint", p -> p.keyword(v -> v))
                    .properties("tags", p -> p.object(v -> v))
                    .properties("span_count", p -> p.long_(v -> v))
            ));
        }
    }

    public void ensureMetricIndex() throws Exception {
        if (!indexExists(props.metricIndex())) {
            client.indices().create(r -> r.index(props.metricIndex()).mappings(m -> m
                    .properties("service_name", p -> p.keyword(v -> v))
                    .properties("service_instance", p -> p.keyword(v -> v))
                    .properties("ts", p -> p.long_(v -> v))
                    .properties("name", p -> p.keyword(v -> v))
                    .properties("value", p -> p.double_(v -> v))
                    .properties("tags", p -> p.object(v -> v))
            ));
        }
    }

    public void ensureLogIndex(String index) throws Exception {
        if (!indexExists(index)) {
            client.indices().create(r -> r.index(index).mappings(m -> m
                    .properties("trace_id", p -> p.keyword(v -> v))
                    .properties("span_id", p -> p.keyword(v -> v))
                    .properties("service_name", p -> p.keyword(v -> v))
                    .properties("service_instance", p -> p.keyword(v -> v))
                    .properties("log_time", p -> p.long_(v -> v))
                    .properties("log_level", p -> p.keyword(v -> v))
                    .properties("thread_name", p -> p.keyword(v -> v))
                    .properties("logger_name", p -> p.keyword(v -> v))
                    .properties("message", p -> p.text(v -> v))
                    .properties("stack_trace", p -> p.text(v -> v))
            ));
        }
    }

    /** 日志索引模板：后续按天生成的索引自动套用映射。 */
    public void ensureLogTemplate() throws Exception {
        try {
            client.indices().putIndexTemplate(r -> r
                    .name(props.getIndexPrefix().replace("-", "") + "-log-template")
                    .indexPatterns(java.util.Collections.singletonList(props.logIndexPattern()))
                    .template(t -> t.mappings(m -> m
                            .properties("trace_id", p -> p.keyword(v -> v))
                            .properties("span_id", p -> p.keyword(v -> v))
                            .properties("service_name", p -> p.keyword(v -> v))
                            .properties("service_instance", p -> p.keyword(v -> v))
                            .properties("log_time", p -> p.long_(v -> v))
                            .properties("log_level", p -> p.keyword(v -> v))
                            .properties("thread_name", p -> p.keyword(v -> v))
                            .properties("logger_name", p -> p.keyword(v -> v))
                            .properties("message", p -> p.text(v -> v))
                            .properties("stack_trace", p -> p.text(v -> v))
                    )));
        } catch (OpenSearchException e) {
            logger.debug("[OpenSearch] 日志索引模板注册失败(可忽略): {}", String.valueOf(e.getMessage()));
        }
    }

    private boolean indexExists(String index) throws Exception {
        return client.indices().exists(r -> r.index(index)).value();
    }

    // ------------------------------------------------------------------
    // 文档编解码
    // ------------------------------------------------------------------

    public Map<String, Object> spanToDoc(SpanDTO s) {
        Map<String, Object> doc = new HashMap<>();
        doc.put("doc_type", DOC_TYPE_SPAN);
        doc.put("trace_id", s.getTraceId());
        doc.put("span_id", s.getSpanId());
        doc.put("parent_span_id", s.getParentSpanId());
        doc.put("service_name", s.getServiceName());
        doc.put("operation_name", s.getOperationName());
        doc.put("span_type", s.getSpanType());
        doc.put("span_layer", s.getSpanLayer());
        doc.put("start_time", s.getStartTime());
        doc.put("end_time", s.getEndTime());
        doc.put("duration", Math.max(0, s.getEndTime() - s.getStartTime()));
        doc.put("error", s.isError());
        doc.put("error_kind", s.getErrorKind());
        doc.put("error_class", s.getErrorClass());
        doc.put("error_message", s.getErrorMessage());
        doc.put("error_stack", s.getErrorStack());
        doc.put("peer", s.getPeer());
        if (s.getTags() != null && !s.getTags().isEmpty()) {
            Map<String, String> safeTags = new HashMap<>(s.getTags().size());
            for (Map.Entry<String, String> e : s.getTags().entrySet()) {
                safeTags.put(e.getKey().replace('.', '_'), e.getValue());
            }
            doc.put("tags", safeTags);
        }
        return doc;
    }

    public SpanDTO docToSpan(Map<String, Object> doc) {
        if (doc == null) {
            return null;
        }
        SpanDTO.SpanDTOBuilder b = SpanDTO.builder()
                .traceId(str(doc.get("trace_id")))
                .spanId(str(doc.get("span_id")))
                .parentSpanId(str(doc.get("parent_span_id")))
                .serviceName(str(doc.get("service_name")))
                .operationName(str(doc.get("operation_name")))
                .spanType(str(doc.get("span_type")))
                .spanLayer(str(doc.get("span_layer")))
                .startTime(longVal(doc.get("start_time")))
                .endTime(longVal(doc.get("end_time")))
                .error(boolVal(doc.get("error")))
                .errorKind(str(doc.get("error_kind")))
                .errorClass(str(doc.get("error_class")))
                .errorMessage(str(doc.get("error_message")))
                .errorStack(str(doc.get("error_stack")))
                .peer(str(doc.get("peer")));
        Object tagsObj = doc.get("tags");
        if (tagsObj instanceof Map) {
            Map<String, String> tags = new HashMap<>();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) tagsObj).entrySet()) {
                String key = String.valueOf(e.getKey()).replace('_', '.');
                tags.put(key, e.getValue() == null ? null : String.valueOf(e.getValue()));
            }
            b.tags(tags);
        }
        return b.build();
    }

    public Map<String, Object> logToDoc(LogDTO log) {
        Map<String, Object> doc = new HashMap<>();
        doc.put("trace_id", log.getTraceId());
        doc.put("span_id", log.getSpanId());
        doc.put("service_name", log.getServiceName());
        doc.put("service_instance", log.getServiceInstance());
        doc.put("log_time", log.getTimestamp());
        doc.put("log_level", log.getLevel());
        doc.put("thread_name", log.getThread());
        doc.put("logger_name", log.getLogger());
        doc.put("message", log.getMessage());
        doc.put("stack_trace", log.getStackTrace());
        return doc;
    }

    public LogDTO docToLog(Map<String, Object> doc) {
        if (doc == null) {
            return null;
        }
        LogDTO log = new LogDTO();
        log.setServiceName(str(doc.get("service_name")));
        log.setServiceInstance(str(doc.get("service_instance")));
        log.setTraceId(str(doc.get("trace_id")));
        log.setSpanId(str(doc.get("span_id")));
        log.setTimestamp(longVal(doc.get("log_time")));
        log.setLevel(str(doc.get("log_level")));
        log.setThread(str(doc.get("thread_name")));
        log.setLogger(str(doc.get("logger_name")));
        log.setMessage(str(doc.get("message")));
        log.setStackTrace(str(doc.get("stack_trace")));
        return log;
    }

    // ------------------------------------------------------------------
    // 写入
    // ------------------------------------------------------------------

    /** 执行批量写入；refresh=WAIT_FOR 保证写入后立即可查询。 */
    public void bulkIndex(String index, List<Map<String, Object>> docs) {
        if (docs == null || docs.isEmpty()) {
            return;
        }
        List<BulkOperation> ops = new ArrayList<>();
        for (Map<String, Object> doc : docs) {
            String id = (String) doc.get("_id");
            doc.remove("_id");
            Map<String, Object> source = new HashMap<>(doc);
            ops.add(BulkOperation.of(o -> {
                if (id == null) {
                    o.index(io -> io.index(index).document(source));
                } else {
                    o.index(io -> io.index(index).id(id).document(source));
                }
                return o;
            }));
        }
        try {
            BulkResponse resp = client.bulk(BulkRequest.of(b -> b.refresh(Refresh.WaitFor).operations(ops)));
            if (resp.errors()) {
                logger.warn("[OpenSearch] 批量写入存在失败项 index={}, items={}", index, resp.items().size());
            }
        } catch (Exception e) {
            logger.error("[OpenSearch] 批量写入失败 index={}: {}", index, String.valueOf(e.getMessage()));
        }
    }

    // ------------------------------------------------------------------
    // 查询错误兜底（索引未就绪 → 空结果，不抛异常）
    // ------------------------------------------------------------------

    public boolean isIndexNotFound(Throwable e) {
        if (e instanceof OpenSearchException) {
            return ((OpenSearchException) e).status() == 404;
        }
        if (e.getCause() != null) {
            return isIndexNotFound(e.getCause());
        }
        return false;
    }

    /** 日志查询时按日期范围展开索引名（限制 max-log-days 天）。 */
    public List<String> logIndices(long startTime, long endTime) {
        List<String> names = new ArrayList<>();
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTimeInMillis(startTime);
        long startDay = cal.get(java.util.Calendar.YEAR) * 372
                + cal.get(java.util.Calendar.DAY_OF_YEAR);
        cal.setTimeInMillis(endTime);
        long endDay = cal.get(java.util.Calendar.YEAR) * 372
                + cal.get(java.util.Calendar.DAY_OF_YEAR);
        int days = (int) Math.min(endDay - startDay, Math.max(1, props.getMaxLogDays()));
        Date d = new Date(startTime);
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTime(d);
        for (int i = 0; i <= days; i++) {
            names.add(props.logIndex(ymd(c.getTime())));
            c.add(java.util.Calendar.DAY_OF_MONTH, 1);
        }
        return names;
    }

    public String ymd(Date date) {
        return YMD_FORMAT.format(date);
    }

    // ------------------------------------------------------------------
    // 通用工具
    // ------------------------------------------------------------------

    private static final java.text.SimpleDateFormat YMD_FORMAT =
            new java.text.SimpleDateFormat("yyyy.MM.dd", java.util.Locale.US);

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static long longVal(Object o) {
        if (o == null) return 0L;
        if (o instanceof Number) return ((Number) o).longValue();
        return Long.parseLong(String.valueOf(o));
    }

    private static boolean boolVal(Object o) {
        if (o == null) return false;
        if (o instanceof Boolean) return (Boolean) o;
        return "true".equalsIgnoreCase(String.valueOf(o));
    }
}