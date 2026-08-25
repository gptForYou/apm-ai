package com.apm.server.storage.support;

import com.apm.common.model.SpanDTO;
import com.apm.common.model.TraceDTO;
import com.apm.server.storage.entity.ApmSpanEntity;
import com.apm.server.storage.mapper.ApmSpanMapper;
import com.apm.server.storage.spi.TraceStorage;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 基于 MyBatis Plus 的 Trace 存储抽象实现。
 * 数据访问全部通过 ApmSpanMapper 完成，子类仅需提供建表 DDL。
 */
public abstract class AbstractMybatisTraceStorage implements TraceStorage {

    protected final ApmSpanMapper spanMapper;
    protected final JdbcTemplate jdbc;

    public AbstractMybatisTraceStorage(ApmSpanMapper spanMapper, JdbcTemplate jdbc) {
        this.spanMapper = spanMapper;
        this.jdbc = jdbc;
    }

    @Override
    public void saveSpans(String serviceName, String serviceInstance, List<SpanDTO> spans) {
        if (spans == null || spans.isEmpty()) {
            return;
        }
        List<ApmSpanEntity> entities = new ArrayList<>();
        for (SpanDTO span : spans) {
            ApmSpanEntity e = new ApmSpanEntity();
            e.setTraceId(span.getTraceId());
            e.setSpanId(span.getSpanId());
            e.setParentSpanId(span.getParentSpanId());
            e.setServiceName(serviceName);
            e.setServiceInstance(serviceInstance);
            e.setOperationName(span.getOperationName());
            e.setSpanType(span.getSpanType());
            e.setSpanLayer(span.getSpanLayer());
            e.setStartTime(span.getStartTime());
            e.setEndTime(span.getEndTime());
            e.setError(span.isError());
            e.setErrorKind(span.getErrorKind());
            e.setErrorClass(span.getErrorClass());
            e.setErrorMessage(span.getErrorMessage());
            e.setErrorStack(span.getErrorStack());
            e.setPeer(span.getPeer());
            e.setTags(mapToJson(span.getTags()));
            e.setLogs("[]");
            entities.add(e);
        }
        spanMapper.batchInsertSpans(entities);
    }

    @Override
    public List<TraceDTO> queryTraces(String serviceName, long startTime, long endTime, int limit, int offset) {
        return queryTraces(serviceName, startTime, endTime, limit, offset, null);
    }

    @Override
    public List<TraceDTO> queryTraces(String serviceName, long startTime, long endTime, int limit, int offset, String traceIdFilter) {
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
                                      long minDuration, long maxDuration,
                                      String sortField, String sortOrder) {
        return doQuery(serviceName, startTime, endTime,
                traceIdFilter, endpointFilter, errorFilter, minDuration, maxDuration,
                sortField, sortOrder, offset, limit);
    }

    @Override
    public List<TraceDTO> queryAllTraces(long startTime, long endTime, int limit, int offset, String traceIdFilter,
                                         String endpointFilter, Boolean errorFilter,
                                         long minDuration, long maxDuration,
                                         String sortField, String sortOrder) {
        return doQuery(null, startTime, endTime,
                traceIdFilter, endpointFilter, errorFilter, minDuration, maxDuration,
                sortField, sortOrder, offset, limit);
    }

    /**
     * 执行聚合分页查询。current 从 1 开始。
     */
    private List<TraceDTO> doQuery(String serviceName, long startTime, long endTime,
                                    String traceIdFilter, String endpointFilter, Boolean errorFilter,
                                    long minDuration, long maxDuration,
                                    String sortField, String sortOrder, long offset, long limit) {
        String field = "startTime".equalsIgnoreCase(sortField) ? "\"startTime\"" : "\"duration\"";
        String order = "asc".equalsIgnoreCase(sortOrder) ? "ASC" : "DESC";
        int err = errorFilter == null ? 0 : (errorFilter ? 1 : -1);
        List<Map<String, Object>> rows = spanMapper.queryTracePage(
                serviceName, startTime, endTime, traceIdFilter, endpointFilter,
                err, minDuration, maxDuration, field, order, (int) offset, (int) limit);
        List<TraceDTO> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            TraceDTO dto = TraceDTO.builder()
                    .traceId(mapGet(row, "traceId"))
                    .serviceName(mapGet(row, "serviceName"))
                    .startTime(longValue(mapGet(row, "startTime")))
                    .duration(longValue(mapGet(row, "duration")))
                    .error(intValue(mapGet(row, "hasError")) == 1)
                    .endpoint(mapGet(row, "endpoint"))
                    .build();
            result.add(dto);
        }
        return result;
    }

    private String mapGet(Map<String, Object> row, String key) {
        if (row.containsKey(key)) {
            return str(row.get(key));
        }
        return str(row.get(key.toUpperCase()));
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private long longValue(Object o) {
        if (o == null) return 0L;
        if (o instanceof Number) return ((Number) o).longValue();
        return Long.parseLong(String.valueOf(o));
    }

    private int intValue(Object o) {
        if (o == null) return 0;
        if (o instanceof Number) return ((Number) o).intValue();
        return Integer.parseInt(String.valueOf(o));
    }

    @Override
    public TraceDTO getTrace(String traceId) {
        LambdaQueryWrapper<ApmSpanEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ApmSpanEntity::getTraceId, traceId)
                .orderByAsc(ApmSpanEntity::getStartTime);
        List<ApmSpanEntity> rows = spanMapper.selectList(wrapper);

        if (rows.isEmpty()) {
            return null;
        }

        long minStart = rows.stream().mapToLong(r -> r.getStartTime() == null ? 0 : r.getStartTime()).min().orElse(0);
        long maxEnd = rows.stream().mapToLong(r -> r.getEndTime() == null ? 0 : r.getEndTime()).max().orElse(0);
        boolean hasError = rows.stream().anyMatch(r -> Boolean.TRUE.equals(r.getError()));

        List<SpanDTO> spans = new ArrayList<>();
        for (ApmSpanEntity row : rows) {
            spans.add(mapRow(row));
        }
        List<SpanDTO> ordered = orderSpansByTree(spans);

        String serviceName = rows.get(0).getServiceName();
        return TraceDTO.builder()
                .traceId(traceId)
                .serviceName(serviceName)
                .startTime(minStart)
                .duration(maxEnd - minStart)
                .error(hasError)
                .spans(ordered)
                .build();
    }

    private List<SpanDTO> orderSpansByTree(List<SpanDTO> spans) {
        Map<String, SpanDTO> byId = new HashMap<>();
        Map<String, List<SpanDTO>> byParent = new HashMap<>();
        for (SpanDTO s : spans) {
            byId.put(s.getSpanId(), s);
            String pid = s.getParentSpanId();
            byParent.computeIfAbsent(pid == null ? "" : pid, k -> new ArrayList<>()).add(s);
        }

        List<SpanDTO> result = new ArrayList<>();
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

    private SpanDTO mapRow(ApmSpanEntity row) {
        SpanDTO.SpanDTOBuilder builder = SpanDTO.builder()
                .traceId(row.getTraceId())
                .spanId(row.getSpanId())
                .parentSpanId(row.getParentSpanId())
                .serviceName(row.getServiceName())
                .operationName(row.getOperationName())
                .spanType(row.getSpanType())
                .spanLayer(row.getSpanLayer())
                .startTime(row.getStartTime() == null ? 0 : row.getStartTime())
                .endTime(row.getEndTime() == null ? 0 : row.getEndTime())
                .error(Boolean.TRUE.equals(row.getError()))
                .errorKind(row.getErrorKind())
                .errorClass(row.getErrorClass())
                .errorMessage(row.getErrorMessage())
                .errorStack(row.getErrorStack())
                .peer(row.getPeer());

        String tagsStr = row.getTags();
        if (tagsStr != null && !tagsStr.equals("{}")) {
            builder.tags(jsonToMap(tagsStr));
        }
        return builder.build();
    }

    @Override
    public List<SpanDTO> queryExitSpans(long startTime) {
        List<ApmSpanEntity> rows = spanMapper.queryExitSpans(startTime);
        List<SpanDTO> spans = new ArrayList<>();
        for (ApmSpanEntity row : rows) {
            spans.add(mapRow(row));
        }
        return spans;
    }

    @Override
    public List<SpanDTO> queryDatabaseSpans(long startTime, long endTime, String serviceName, int limit) {
        List<ApmSpanEntity> rows = spanMapper.queryDatabaseSpans(startTime, endTime, serviceName, limit);
        List<SpanDTO> spans = new ArrayList<>();
        for (ApmSpanEntity row : rows) {
            spans.add(mapRow(row));
        }
        return spans;
    }

    @Override
    public List<String> queryServiceNames(long startTime) {
        return spanMapper.queryServiceNames(startTime);
    }

    @Override
    public long countTraces(String serviceName, long startTime, long endTime,
                            String traceIdFilter, String endpointFilter, Boolean errorFilter,
                            long minDuration, long maxDuration) {
        int err = errorFilter == null ? 0 : (errorFilter ? 1 : -1);
        return spanMapper.countTracePage(serviceName, startTime, endTime,
                traceIdFilter, endpointFilter, err, minDuration, maxDuration);
    }

    @Override
    public void deleteBefore(long cutoffTime) {
        int deleted = jdbc.update("DELETE FROM apm_span WHERE start_time < ?", cutoffTime);
        if (deleted > 0) {
            org.slf4j.LoggerFactory.getLogger(AbstractMybatisTraceStorage.class)
                    .info("[Storage] TTL trace cleanup done, deleted {} rows before={}", deleted, cutoffTime);
        }
    }

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private Map<String, String> jsonToMap(String json) {
        if (json == null || json.equals("{}")) return new HashMap<>();
        try {
            return OBJECT_MAPPER.readValue(json, new TypeReference<Map<String, String>>() {
            });
        } catch (Exception e) {
            return new HashMap<>();
        }
    }

    private String mapToJson(Map<String, String> map) {
        if (map == null || map.isEmpty()) return "{}";
        try {
            return OBJECT_MAPPER.writeValueAsString(map);
        } catch (Exception e) {
            return "{}";
        }
    }
}