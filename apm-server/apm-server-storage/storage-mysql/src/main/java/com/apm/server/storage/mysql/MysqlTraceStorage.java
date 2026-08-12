package com.apm.server.storage.mysql;

import com.apm.common.model.SpanDTO;
import com.apm.common.model.TraceDTO;
import com.apm.server.storage.spi.TraceStorage;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.Lists;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * MySQL 存储实现 —— 生产模式使用
 */
public class MysqlTraceStorage implements TraceStorage {

    private static final Logger logger = LoggerFactory.getLogger(MysqlTraceStorage.class);

    private final JdbcTemplate jdbc;

    public MysqlTraceStorage(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void init() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS apm_span (" +
                "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                "trace_id VARCHAR(64) NOT NULL, " +
                "span_id VARCHAR(32) NOT NULL, " +
                "parent_span_id VARCHAR(32), " +
                "service_name VARCHAR(128), " +
                "service_instance VARCHAR(128), " +
                "operation_name VARCHAR(512), " +
                "span_type VARCHAR(16), " +
                "span_layer VARCHAR(16), " +
                "start_time BIGINT, " +
                "end_time BIGINT, " +
                "is_error TINYINT(1) DEFAULT 0, " +
                "error_kind VARCHAR(128), " +
                "error_class VARCHAR(256), " +
                "error_message VARCHAR(2000), " +
                "error_stack TEXT, " +
                "peer VARCHAR(256), " +
                "tags TEXT, " +
                "logs TEXT, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "INDEX idx_trace(trace_id), " +
                "INDEX idx_service_time(service_name, start_time)" +
                ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");

        // 兼容已存在的旧表：补齐异常字段列
        String[] addCols = {
                "ALTER TABLE apm_span ADD COLUMN error_kind VARCHAR(128)",
                "ALTER TABLE apm_span ADD COLUMN error_class VARCHAR(256)",
                "ALTER TABLE apm_span ADD COLUMN error_message VARCHAR(2000)",
                "ALTER TABLE apm_span ADD COLUMN error_stack TEXT"
        };
        for (String ddl : addCols) {
            try {
                jdbc.execute(ddl);
            } catch (Exception ignore) {
                // 已存在则忽略
            }
        }

        logger.info("[Storage-MySQL] Tables initialized.");
    }

    @Override
    public void saveSpans(String serviceName, String serviceInstance, List<SpanDTO> spans) {
        String sql = "INSERT INTO apm_span (trace_id, span_id, parent_span_id, service_name, service_instance, " +
                "operation_name, span_type, span_layer, start_time, end_time, is_error, " +
                "error_kind, error_class, error_message, error_stack, peer, tags, logs) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        List<Object[]> batchArgs = new ArrayList<>();
        for (SpanDTO span : spans) {
            batchArgs.add(new Object[]{
                    span.getTraceId(),
                    span.getSpanId(),
                    span.getParentSpanId(),
                    serviceName,
                    serviceInstance,
                    span.getOperationName(),
                    span.getSpanType(),
                    span.getSpanLayer(),
                    span.getStartTime(),
                    span.getEndTime(),
                    span.isError() ? 1 : 0,
                    span.getErrorKind(),
                    span.getErrorClass(),
                    span.getErrorMessage(),
                    span.getErrorStack(),
                    span.getPeer(),
                    mapToJson(span.getTags()),
                    "[]"
            });
        }
        jdbc.batchUpdate(sql, batchArgs);
        logger.debug("[Storage-MySQL] Saved {} spans for {}@{}", spans.size(), serviceName, serviceInstance);
    }

    @Override
    public List<TraceDTO> queryTraces(String serviceName, long startTime, long endTime, int limit, int offset) {
        return queryTraces(serviceName, startTime, endTime, limit, offset, null);
    }

    @Override
    public List<TraceDTO> queryTraces(String serviceName, long startTime, long endTime, int limit, int offset, String traceIdFilter) {
        String sql = "SELECT trace_id, service_name, MIN(start_time) as start_time, " +
                "MAX(end_time) - MIN(start_time) as duration, " +
                "MAX(CASE WHEN is_error THEN 1 ELSE 0 END) as has_error " +
                "FROM apm_span WHERE service_name = ? AND start_time BETWEEN ? AND ? ";
        List<Object> params = new ArrayList<>(Lists.newArrayList(serviceName, startTime, endTime));

        if (traceIdFilter != null && !traceIdFilter.trim().isEmpty()) {
            sql += "AND trace_id LIKE ? ";
            params.add("%" + traceIdFilter + "%");
        }
        sql += "GROUP BY trace_id, service_name ORDER BY start_time DESC LIMIT ? OFFSET ?";
        params.add(limit);
        params.add(offset);

        Object[] args = params.toArray();
        return jdbc.query(sql, (rs, rowNum) -> TraceDTO.builder()
                .traceId(rs.getString("trace_id"))
                .serviceName(rs.getString("service_name"))
                .startTime(rs.getLong("start_time"))
                .duration(rs.getLong("duration"))
                .error(rs.getInt("has_error") == 1)
                .build(),
                args);
    }

    @Override
    public List<TraceDTO> queryAllTraces(long startTime, long endTime, int limit, int offset, String traceIdFilter) {
        return queryAllTraces(startTime, endTime, limit, offset, traceIdFilter, null, null, 0, 0, null, null);
    }

    @Override
    public List<TraceDTO> queryTraces(String serviceName, long startTime, long endTime, int limit, int offset,
                                      String traceIdFilter, String endpointFilter, Boolean errorFilter,
                                      long minDuration, long maxDuration,
                                      String sortField, String sortOrder) {
        List<Object> whereParams = new ArrayList<>(Lists.newArrayList(serviceName, startTime, endTime));
        return doQuery("WHERE service_name = ? AND start_time BETWEEN ? AND ?", whereParams,
                "trace_id, service_name", traceIdFilter, endpointFilter, errorFilter, minDuration, maxDuration,
                sortField, sortOrder, limit, offset);
    }

    @Override
    public List<TraceDTO> queryAllTraces(long startTime, long endTime, int limit, int offset, String traceIdFilter,
                                         String endpointFilter, Boolean errorFilter,
                                         long minDuration, long maxDuration,
                                         String sortField, String sortOrder) {
        List<Object> whereParams = new ArrayList<>(Lists.newArrayList(startTime, endTime));
        return doQuery("WHERE start_time BETWEEN ? AND ?", whereParams,
                "trace_id", traceIdFilter, endpointFilter, errorFilter, minDuration, maxDuration,
                sortField, sortOrder, limit, offset);
    }

    /**
     * 公共查询：拼接 WHERE / HAVING / ORDER BY / 分页。
     */
    private List<TraceDTO> doQuery(String whereClause, List<Object> whereParams, String groupBy,
                                   String traceIdFilter, String endpointFilter, Boolean errorFilter,
                                   long minDuration, long maxDuration,
                                   String sortField, String sortOrder, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT trace_id, service_name, MIN(start_time) as start_time, ")
                .append("MAX(end_time) - MIN(start_time) as duration, ")
                .append("MAX(CASE WHEN is_error THEN 1 ELSE 0 END) as has_error, ")
                .append("MIN(CASE WHEN span_type = 'ENTRY' THEN operation_name ELSE NULL END) as endpoint ")
                .append("FROM apm_span ")
                .append(whereClause);
        List<Object> params = new ArrayList<>(whereParams);

        if (traceIdFilter != null && !traceIdFilter.trim().isEmpty()) {
            sql.append(" AND trace_id LIKE ?");
            params.add("%" + traceIdFilter + "%");
        }
        if (endpointFilter != null && !endpointFilter.trim().isEmpty()) {
            sql.append(" AND operation_name LIKE ?");
            params.add("%" + endpointFilter + "%");
        }
        sql.append(" GROUP BY ").append(groupBy);

        StringBuilder having = new StringBuilder();
        if (errorFilter != null) {
            having.append("has_error = ").append(errorFilter ? 1 : 0);
        }
        if (minDuration > 0 || maxDuration > 0) {
            if (having.length() > 0) {
                having.append(" AND ");
            }
            if (minDuration > 0 && maxDuration > 0) {
                having.append("(MAX(end_time) - MIN(start_time)) BETWEEN ? AND ?");
                params.add(minDuration);
                params.add(maxDuration);
            } else if (minDuration > 0) {
                having.append("(MAX(end_time) - MIN(start_time)) >= ?");
                params.add(minDuration);
            } else {
                having.append("(MAX(end_time) - MIN(start_time)) <= ?");
                params.add(maxDuration);
            }
        }
        if (having.length() > 0) {
            sql.append(" HAVING ").append(having);
        }

        String field = "startTime".equalsIgnoreCase(sortField) ? "start_time" : "duration";
        String order = "asc".equalsIgnoreCase(sortOrder) ? "ASC" : "DESC";
        sql.append(" ORDER BY ").append(field).append(" ").append(order).append(" LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);

        Object[] args = params.toArray();
        return jdbc.query(sql.toString(), (rs, rowNum) -> TraceDTO.builder()
                .traceId(rs.getString("trace_id"))
                .serviceName(rs.getString("service_name"))
                .endpoint(rs.getString("endpoint"))
                .startTime(rs.getLong("start_time"))
                .duration(rs.getLong("duration"))
                .error(rs.getInt("has_error") == 1)
                .build(),
                args);
    }

    @Override
    public TraceDTO getTrace(String traceId) {
        String sql = "SELECT * FROM apm_span WHERE trace_id = ? ORDER BY start_time ASC";
        List<SpanDTO> spans = jdbc.query(sql, (rs, rowNum) -> mapRow(rs), traceId);

        if (spans.isEmpty()) {
            return null;
        }

        long minStart = spans.stream().mapToLong(SpanDTO::getStartTime).min().orElse(0);
        long maxEnd = spans.stream().mapToLong(SpanDTO::getEndTime).max().orElse(0);
        boolean hasError = spans.stream().anyMatch(SpanDTO::isError);

        // 按 span 树前序遍历重新排序：父 span 在前，子 span 紧随其后
        List<SpanDTO> ordered = orderSpansByTree(spans);

        return TraceDTO.builder()
                .traceId(traceId)
                .startTime(minStart)
                .duration(maxEnd - minStart)
                .error(hasError)
                .spans(ordered)
                .build();
    }

    /**
     * 按 span 树前序遍历排列：先父后子，兄弟间按 start_time 排序。
     */
    private List<SpanDTO> orderSpansByTree(List<SpanDTO> spans) {
        Map<String, SpanDTO> byId = new LinkedHashMap<>();
        Map<String, List<SpanDTO>> byParent = new HashMap<>();
        for (SpanDTO s : spans) {
            byId.put(s.getSpanId(), s);
            String pid = s.getParentSpanId();
            byParent.computeIfAbsent(pid == null ? "" : pid, k -> new ArrayList<>()).add(s);
        }

        List<SpanDTO> result = new ArrayList<>();
        // 收集根节点（无父 span 或父 span 不在本 trace 中）
        List<SpanDTO> roots = spans.stream()
                .filter(s -> {
                    String pid = s.getParentSpanId();
                    return pid == null || pid.isEmpty() || !byId.containsKey(pid);
                })
                .sorted(Comparator.comparingLong(SpanDTO::getStartTime))
                .collect(Collectors.toList());

        dfsAppend(roots, byParent, result);
        return result;
    }

    private void dfsAppend(List<SpanDTO> parents, Map<String, List<SpanDTO>> byParent, List<SpanDTO> result) {
        for (SpanDTO parent : parents) {
            result.add(parent);
            List<SpanDTO> children = byParent.getOrDefault(parent.getSpanId(), Collections.emptyList());
            children.sort(Comparator.comparingLong(SpanDTO::getStartTime));
            dfsAppend(children, byParent, result);
        }
    }

    private SpanDTO mapRow(ResultSet rs) throws java.sql.SQLException {
        SpanDTO.SpanDTOBuilder builder = SpanDTO.builder()
                .traceId(rs.getString("trace_id"))
                .spanId(rs.getString("span_id"))
                .parentSpanId(rs.getString("parent_span_id"))
                .serviceName(rs.getString("service_name"))
                .operationName(rs.getString("operation_name"))
                .spanType(rs.getString("span_type"))
                .spanLayer(rs.getString("span_layer"))
                .startTime(rs.getLong("start_time"))
                .endTime(rs.getLong("end_time"))
                .error(rs.getBoolean("is_error"))
                .errorKind(rs.getString("error_kind"))
                .errorClass(rs.getString("error_class"))
                .errorMessage(rs.getString("error_message"))
                .errorStack(rs.getString("error_stack"))
                .peer(rs.getString("peer"));

        String tagsStr = rs.getString("tags");
        if (tagsStr != null && !tagsStr.equals("{}")) {
            builder.tags(jsonToMap(tagsStr));
        }
        return builder.build();
    }

    @Override
    public List<SpanDTO> queryExitSpans(long startTime) {
        String sql = "SELECT * FROM apm_span WHERE span_type = 'EXIT' AND start_time >= ? " +
                "ORDER BY start_time DESC LIMIT 10000";
        return jdbc.query(sql, (rs, rowNum) -> mapRow(rs), startTime);
    }

    @Override
    public List<String> queryServiceNames(long startTime) {
        String sql = "SELECT DISTINCT service_name FROM apm_span " +
                "WHERE span_type = 'ENTRY' AND start_time >= ?";
        return jdbc.queryForList(sql, String.class, startTime);
    }

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private Map<String, String> jsonToMap(String json) {
        if (json == null || json.equals("{}")) return new HashMap<>();
        try {
            return OBJECT_MAPPER.readValue(json, new TypeReference<Map<String, String>>() {
            });
        } catch (Exception e) {
            logger.warn("Failed to parse tags JSON: {}", e.getMessage());
            return new HashMap<>();
        }
    }

    private String mapToJson(Map<String, String> map) {
        if (map == null || map.isEmpty()) return "{}";
        try {
            return OBJECT_MAPPER.writeValueAsString(map);
        } catch (Exception e) {
            logger.warn("Failed to serialize tags: {}", e.getMessage());
            return "{}";
        }
    }

    @Override
    public long countTraces(String serviceName, long startTime, long endTime,
                            String traceIdFilter, String endpointFilter, Boolean errorFilter,
                            long minDuration, long maxDuration) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM apm_span WHERE span_type = 'ENTRY'");
        List<Object> params = new ArrayList<>();

        if (serviceName != null && !serviceName.trim().isEmpty()) {
            sql.append(" AND service_name = ?");
            params.add(serviceName);
        }
        sql.append(" AND start_time >= ? AND start_time <= ?");
        params.add(startTime);
        params.add(endTime);

        if (traceIdFilter != null && !traceIdFilter.trim().isEmpty()) {
            sql.append(" AND trace_id LIKE ?");
            params.add("%" + traceIdFilter + "%");
        }
        if (endpointFilter != null && !endpointFilter.trim().isEmpty()) {
            sql.append(" AND operation_name LIKE ?");
            params.add("%" + endpointFilter + "%");
        }
        if (errorFilter != null) {
            sql.append(" AND has_error = ?");
            params.add(errorFilter ? 1 : 0);
        }
        if (minDuration > 0) {
            sql.append(" AND duration >= ?");
            params.add(minDuration);
        }
        if (maxDuration > 0) {
            sql.append(" AND duration <= ?");
            params.add(maxDuration);
        }

        return jdbc.queryForObject(sql.toString(), Long.class, params.toArray());
    }
}
