package com.apm.server.query;

import com.apm.common.model.TraceDTO;
import com.apm.server.storage.spi.TraceStorage;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Trace 查询 REST API
 */
@RestController
@RequestMapping("/api/traces")
@CrossOrigin(origins = "*")
public class TraceQueryController {

    private final TraceStorage storage;

    public TraceQueryController(TraceStorage storage) {
        this.storage = storage;
    }

    /**
     * 查询 Trace 列表
     * GET /api/traces?service=xxx&start=xxx&end=xxx&traceId=xxx&endpoint=xxx&status=error|ok&minDuration=xxx&maxDuration=xxx&sort=duration&order=desc&limit=20&offset=0
     * service 为空时查询所有服务
     */
    @GetMapping
    public ResponseEntity<Map<String, Object>> listTraces(
            @RequestParam(required = false) String service,
            @RequestParam long start,
            @RequestParam long end,
            @RequestParam(required = false) String traceId,
            @RequestParam(required = false) String endpoint,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long minDuration,
            @RequestParam(required = false) Long maxDuration,
            @RequestParam(defaultValue = "startTime") String sort,
            @RequestParam(defaultValue = "desc") String order,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(defaultValue = "0") int offset) {

        Boolean errorFilter = null;
        if ("error".equalsIgnoreCase(status)) {
            errorFilter = true;
        } else if ("ok".equalsIgnoreCase(status)) {
            errorFilter = false;
        }

        long minDur = minDuration == null ? 0 : minDuration;
        long maxDur = maxDuration == null ? 0 : maxDuration;

        List<TraceDTO> traces = service != null && !service.trim().isEmpty()
                ? storage.queryTraces(service, start, end, limit, offset, traceId, endpoint, errorFilter, minDur, maxDur, sort, order)
                : storage.queryAllTraces(start, end, limit, offset, traceId, endpoint, errorFilter, minDur, maxDur, sort, order);

        long total = storage.countTraces(service, start, end,
                traceId, endpoint, errorFilter, minDur, maxDur);

        Map<String, Object> result = new HashMap<>();
        result.put("traces", traces);
        result.put("total", total);
        return ResponseEntity.ok(result);
    }

    /**
     * 查询单条 Trace 详情（含所有 Span）
     * GET /api/traces/{traceId}
     */
    @GetMapping("/{traceId}")
    public ResponseEntity<TraceDTO> getTrace(@PathVariable String traceId) {
        TraceDTO trace = storage.getTrace(traceId);
        if (trace == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(trace);
    }
}
