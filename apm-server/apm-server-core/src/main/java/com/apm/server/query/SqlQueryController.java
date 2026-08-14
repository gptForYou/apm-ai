package com.apm.server.query;

import com.apm.common.model.SpanDTO;
import com.apm.common.model.SqlStatementDTO;
import com.apm.server.storage.spi.TraceStorage;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据库 SQL 监控查询 REST API
 * <p>
 * 参考 SkyWalking statement TopN 分析：按数据库实例 → SQL 语句聚合
 * 执行次数 / 平均耗时 / 错误率，支持按耗时或次数排序。
 */
@RestController
@RequestMapping("/api/database")
@CrossOrigin(origins = "*")
public class SqlQueryController {

    private final TraceStorage storage;

    public SqlQueryController(TraceStorage storage) {
        this.storage = storage;
    }

    /**
     * SQL 语句 TopN 统计
     * GET /api/database/sqls?service=xxx&start=xxx&end=xxx&sort=duration|count&top=20&minCount=1
     */
    @GetMapping("/sqls")
    public ResponseEntity<Map<String, Object>> sqlStatements(
            @RequestParam(required = false) String service,
            @RequestParam long start,
            @RequestParam long end,
            @RequestParam(defaultValue = "duration") String sort,
            @RequestParam(defaultValue = "20") int top,
            @RequestParam(defaultValue = "1") int minCount) {

        int limit = Math.max(1, Math.min(top, 200)) * 200; // 内存聚合需足够原始样本
        List<SpanDTO> spans = storage.queryDatabaseSpans(start, end, service, limit);

        Map<String, SqlStatementDTO> agg = aggregate(spans);
        List<SqlStatementDTO> list = new ArrayList<>(agg.values());
        list.removeIf(s -> s.getCount() < minCount);

        Comparator<SqlStatementDTO> cmp = "count".equalsIgnoreCase(sort)
                ? Comparator.comparingLong(SqlStatementDTO::getCount)
                : Comparator.comparingDouble(SqlStatementDTO::getAvgDuration);
        list.sort(cmp.reversed());
        int to = Math.min(list.size(), Math.max(1, top));
        List<SqlStatementDTO> page = list.subList(0, to);

        Map<String, Object> result = new HashMap<>();
        result.put("statements", page);
        result.put("total", list.size());
        result.put("dbCount", countDbInstances(agg));
        return ResponseEntity.ok(result);
    }

    /**
     * 数据库实例概览（按 db.instance 聚合）
     * GET /api/database/instances?service=xxx&start=xxx&end=xxx
     */
    @GetMapping("/instances")
    public ResponseEntity<Map<String, Object>> instances(
            @RequestParam(required = false) String service,
            @RequestParam long start,
            @RequestParam long end) {

        int limit = 200 * 200;
        List<SpanDTO> spans = storage.queryDatabaseSpans(start, end, service, limit);

        Map<String, Map<String, Object>> byInstance = new HashMap<>();
        for (SpanDTO span : spans) {
            Map<String, String> tags = span.getTags() == null ? new HashMap<>() : span.getTags();
            String instance = tags.getOrDefault("db.instance", "");
            String dbType = tags.getOrDefault("db.type", "");
            String peer = tags.getOrDefault("db.peer", span.getPeer() == null ? "" : span.getPeer());
            String key = dbType + "|" + instance;
            Map<String, Object> agg = byInstance.computeIfAbsent(key, k -> {
                Map<String, Object> m = new HashMap<>();
                m.put("dbType", dbType);
                m.put("dbInstance", instance);
                m.put("peer", peer);
                m.put("count", 0L);
                m.put("totalDuration", 0L);
                m.put("errorCount", 0L);
                m.put("lastTime", 0L);
                return m;
            });
            long dur = Math.max(0, span.getEndTime() - span.getStartTime());
            agg.put("count", (Long) agg.get("count") + 1);
            agg.put("totalDuration", (Long) agg.get("totalDuration") + dur);
            if (span.isError()) {
                agg.put("errorCount", (Long) agg.get("errorCount") + 1);
            }
            long last = span.getStartTime();
            if (last > (Long) agg.get("lastTime")) {
                agg.put("lastTime", last);
            }
        }

        for (Map<String, Object> m : byInstance.values()) {
            long count = (Long) m.get("count");
            long totalDur = (Long) m.get("totalDuration");
            m.put("avgDuration", count > 0 ? round2(totalDur * 1.0 / count) : 0);
            m.put("maxDuration", maxDurationByInstance(spans, m));
            m.put("errorRate", count > 0 ? round2((Long) m.get("errorCount") * 100.0 / count) : 0);
        }

        List<Map<String, Object>> list = new ArrayList<>(byInstance.values());
        list.sort(Comparator.comparingLong(m -> -(Long) m.get("count")));

        Map<String, Object> result = new HashMap<>();
        result.put("instances", list);
        return ResponseEntity.ok(result);
    }

    private Map<String, SqlStatementDTO> aggregate(List<SpanDTO> spans) {
        Map<String, SqlStatementDTO> agg = new HashMap<>();
        for (SpanDTO span : spans) {
            Map<String, String> tags = span.getTags() == null ? new HashMap<>() : span.getTags();
            String dbType = tags.getOrDefault("db.type", "");
            String dbInstance = tags.getOrDefault("db.instance", "");
            String peer = tags.getOrDefault("db.peer", span.getPeer() == null ? "" : span.getPeer());
            String rawStatement = tags.getOrDefault("db.statement.sql",
                    tags.getOrDefault("db.statement", ""));
            if (rawStatement == null || rawStatement.trim().isEmpty()) {
                continue;
            }
            String normalized = normalizeStatement(rawStatement);
            String key = dbType + "|" + dbInstance + "|" + normalized;

            SqlStatementDTO existing = agg.get(key);
            long dur = Math.max(0, span.getEndTime() - span.getStartTime());
            if (existing == null) {
                agg.put(key, SqlStatementDTO.builder()
                        .dbType(dbType)
                        .dbInstance(dbInstance)
                        .peer(peer)
                        .statement(normalized)
                        .sampleSql(rawStatement.length() > 500 ? rawStatement.substring(0, 500) : rawStatement)
                        .count(1)
                        .totalDuration(dur)
                        .avgDuration(dur)
                        .maxDuration(dur)
                        .minDuration(dur)
                        .errorCount(span.isError() ? 1 : 0)
                        .lastTime(span.getStartTime())
                        .build());
            } else {
                existing.setCount(existing.getCount() + 1);
                existing.setTotalDuration(existing.getTotalDuration() + dur);
                existing.setMaxDuration(Math.max(existing.getMaxDuration(), dur));
                existing.setMinDuration(Math.min(existing.getMinDuration(), dur));
                if (span.isError()) {
                    existing.setErrorCount(existing.getErrorCount() + 1);
                }
                if (span.getStartTime() > existing.getLastTime()) {
                    existing.setLastTime(span.getStartTime());
                    existing.setSampleSql(rawStatement.length() > 500 ? rawStatement.substring(0, 500) : rawStatement);
                }
            }
        }
        for (SqlStatementDTO s : agg.values()) {
            s.setAvgDuration(round2(s.getTotalDuration() * 1.0 / s.getCount()));
        }
        return agg;
    }

    private long maxDurationByInstance(List<SpanDTO> spans, Map<String, Object> instance) {
        String dbType = (String) instance.get("dbType");
        String dbInstance = (String) instance.get("dbInstance");
        long max = 0;
        for (SpanDTO span : spans) {
            Map<String, String> tags = span.getTags() == null ? new HashMap<>() : span.getTags();
            if (dbType.equals(tags.getOrDefault("db.type", ""))
                    && dbInstance.equals(tags.getOrDefault("db.instance", ""))) {
                max = Math.max(max, Math.max(0, span.getEndTime() - span.getStartTime()));
            }
        }
        return max;
    }

    private int countDbInstances(Map<String, SqlStatementDTO> agg) {
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (SqlStatementDTO s : agg.values()) {
            keys.add(s.getDbType() + "|" + s.getDbInstance());
        }
        return keys.size();
    }

    /**
     * SQL 归一化：统一小写、折叠空白、去掉字符串/数字字面量，用于聚合相同模板语句。
     */
    static String normalizeStatement(String sql) {
        if (sql == null) return "";
        String s = sql.trim().toLowerCase();
        // 去注释
        s = s.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("--[^\\r\\n]*", " ");
        StringBuilder sb = new StringBuilder(s.length());
        boolean inString = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'') {
                if (inString) {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '\'') {
                        i++;
                        continue;
                    }
                    inString = false;
                    sb.append('?');
                } else {
                    inString = true;
                }
                continue;
            }
            if (inString) {
                continue;
            }
            if (Character.isDigit(c)) {
                // 数字字面量 → 折叠为 ？
                if (sb.length() == 0 || sb.charAt(sb.length() - 1) != '?') {
                    sb.append('?');
                }
                while (i + 1 < s.length() && Character.isDigit(s.charAt(i + 1))) {
                    i++;
                }
                continue;
            }
            sb.append(c);
        }
        // 折叠空白
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}