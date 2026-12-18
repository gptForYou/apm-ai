package com.apm.server.storage.opensearch;

import com.apm.common.model.LogDTO;
import com.apm.server.storage.spi.LogStorage;
import org.opensearch.client.json.JsonData;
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

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenSearch 日志存储 —— 按天索引 {@code apm-log-YYYY.MM.dd}，message 走全文检索（BM25），
 * 是 AI 日志分析（RAG/LLM 定位根因）的数据底座。
 */
public class OpenSearchLogStorage implements LogStorage {

    private static final Logger logger = LoggerFactory.getLogger(OpenSearchLogStorage.class);

    private final OpenSearchClient client;
    private final OpenSearchProperties props;
    private final OpenSearchSupport support;

    public OpenSearchLogStorage(OpenSearchClient client, OpenSearchProperties props, OpenSearchSupport support) {
        this.client = client;
        this.props = props;
        this.support = support;
    }

    @Override
    public void saveLogs(List<LogDTO> logs) {
        if (logs == null || logs.isEmpty()) {
            return;
        }
        Map<String, List<Map<String, Object>>> byIndex = new LinkedHashMap<>();
        for (LogDTO log : logs) {
            String index = props.logIndex(support.ymd(new Date(log.getTimestamp())));
            byIndex.computeIfAbsent(index, k -> new ArrayList<>()).add(support.logToDoc(log));
        }
        for (Map.Entry<String, List<Map<String, Object>>> e : byIndex.entrySet()) {
            try {
                support.ensureLogIndex(e.getKey());
            } catch (Exception ex) {
                logger.warn("[OpenSearch] 日志索引创建失败 {}: {}", e.getKey(), String.valueOf(ex.getMessage()));
                return;
            }
            support.bulkIndex(e.getKey(), e.getValue());
        }
    }

    private Query buildLogQuery(long startTime, long endTime, String service, String level, String traceId, String content) {
        List<Query> must = new ArrayList<>();
        must.add(Query.of(q -> q.range(r -> r.field("log_time")
                .gte(org.opensearch.client.json.JsonData.of(startTime))
                .lte(org.opensearch.client.json.JsonData.of(endTime)))));
        if (service != null && !service.trim().isEmpty()) {
            must.add(Query.of(q -> q.term(t -> t.field("service_name")
                    .value(FieldValue.of(service.trim())))));
        }
        if (level != null && !level.trim().isEmpty()) {
            must.add(Query.of(q -> q.term(t -> t.field("log_level")
                    .value(FieldValue.of(level.trim())))));
        }
        if (traceId != null && !traceId.trim().isEmpty()) {
            must.add(Query.of(q -> q.wildcard(w -> w.field("trace_id")
                    .value("*" + traceId.trim() + "*"))));
        }
        if (content != null && !content.trim().isEmpty()) {
            // 内容模糊搜索：match_phrase 支持短语分词匹配，配合 highlight 高亮
            must.add(Query.of(q -> q.matchPhrase(m -> m.field("message")
                    .query(content.trim()))));
        }
        return Query.of(q -> q.bool(b -> b.must(must)));
    }

    @Override
    public List<LogDTO> queryLogs(long startTime, long endTime, String service, String level, String traceId,
                                  int limit, int offset) {
        return queryLogs(startTime, endTime, service, level, traceId, null, limit, offset);
    }

    @Override
    public long countLogs(long startTime, long endTime, String service, String level, String traceId) {
        return countLogs(startTime, endTime, service, level, traceId, null);
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public List<LogDTO> queryLogs(long startTime, long endTime, String service, String level, String traceId,
                                  String content, int limit, int offset) {
        List<LogDTO> logs = new ArrayList<>();
        try {
            Query query = buildLogQuery(startTime, endTime, service, level, traceId, content);
            SearchRequest.Builder req = new SearchRequest.Builder();
            req.index(support.logIndices(startTime, endTime))
                    .ignoreUnavailable(true)
                    .query(query)
                    .size(Math.min(Math.max(limit, 1), props.getMaxResultWindow()))
                    .from(Math.max(offset, 0))
                    .sort(so -> so.field(f -> f.field("log_time").order(SortOrder.Desc)));
            if (content != null && !content.trim().isEmpty()) {
                req.highlight(h -> h
                        .fields("message", f -> f.preTags("<mark class=\"log-hl\">").postTags("</mark>"))
                        .requireFieldMatch(false));
            }
            SearchResponse<Map> resp = client.search(req.build(), Map.class);
            for (org.opensearch.client.opensearch.core.search.Hit<Map> h : resp.hits().hits()) {
                LogDTO dto = support.docToLog(h.source());
                if (dto != null) {
                    if (content != null && !content.trim().isEmpty()) {
                        Map<String, List<String>> hl = h.highlight();
                        if (hl != null && hl.get("message") != null && !hl.get("message").isEmpty()) {
                            dto.setHighlightedMessage(hl.get("message").get(0));
                        }
                    }
                    logs.add(dto);
                }
            }
        } catch (OpenSearchException e) {
            if (!support.isIndexNotFound(e)) {
                logger.warn("[OpenSearch] queryLogs 失败: {}", String.valueOf(e.getMessage()));
            }
        } catch (Exception e) {
            logger.warn("[OpenSearch] queryLogs 异常: {}", String.valueOf(e.getMessage()));
        }
        return logs;
    }

    @Override
    public long countLogs(long startTime, long endTime, String service, String level, String traceId, String content) {
        try {
            Query query = buildLogQuery(startTime, endTime, service, level, traceId, content);
            return client.count(CountRequest.of(c ->
                    c.index(support.logIndices(startTime, endTime))
                     .ignoreUnavailable(true)
                     .query(query))).count();
        } catch (OpenSearchException e) {
            if (!support.isIndexNotFound(e)) {
                logger.warn("[OpenSearch] countLogs 失败: {}", String.valueOf(e.getMessage()));
            }
        } catch (Exception e) {
            logger.warn("[OpenSearch] countLogs 异常: {}", String.valueOf(e.getMessage()));
        }
        return 0;
    }

    @Override
    public void init() {
        support.init();
    }

    @Override
    public void deleteBefore(long cutoffTime) {
        // 按天索引：早于 cutoff 日期的索引整索引删除；cutoff 当天索引只删 log_time < cutoffTime 的文档，
        // 避免保留更早历史索引，也避免误删 cutoff 当天较新的日志。
        ZoneId zone = props.zoneId();
        LocalDate cutoffDate = Instant.ofEpochMilli(cutoffTime).atZone(zone).toLocalDate();
        int deletedIndices = 0;
        long deletedDocs = 0;
        try {
            org.opensearch.client.opensearch.indices.GetIndexResponse response = client.indices().get(g -> g
                    .index(props.logIndexPattern())
                    .ignoreUnavailable(true)
                    .allowNoIndices(true));
            for (String index : response.result().keySet()) {
                LocalDate indexDate = support.parseLogIndexDate(index);
                if (indexDate == null || indexDate.isAfter(cutoffDate)) {
                    continue;
                }
                try {
                    if (indexDate.isBefore(cutoffDate)) {
                        client.indices().delete(d -> d.index(index).ignoreUnavailable(true));
                        deletedIndices++;
                    } else {
                        org.opensearch.client.opensearch.core.DeleteByQueryResponse resp = client.deleteByQuery(d -> d
                                .index(index)
                                .ignoreUnavailable(true)
                                .refresh(true)
                                .query(q -> q.range(r -> r.field("log_time")
                                        .lt(JsonData.of(cutoffTime)))));
                        if (resp.deleted() != null) {
                            deletedDocs += resp.deleted();
                        }
                    }
                } catch (Exception e) {
                    logger.warn("[OpenSearch] TTL log cleanup failed index={}: {}", index, String.valueOf(e.getMessage()));
                }
            }
        } catch (OpenSearchException e) {
            if (!support.isIndexNotFound(e)) {
                logger.warn("[OpenSearch] TTL log index list failed: {}", String.valueOf(e.getMessage()));
            }
        } catch (Exception e) {
            logger.warn("[OpenSearch] TTL log cleanup failed: {}", String.valueOf(e.getMessage()));
        }
        if (deletedIndices > 0 || deletedDocs > 0) {
            logger.info("[OpenSearch] TTL log cleanup done, deleted {} indices and {} documents before={}",
                    deletedIndices, deletedDocs, cutoffTime);
        }
    }
}
