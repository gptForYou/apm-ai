package com.apm.server.query;

import com.apm.common.model.JvmMetricDTO;
import com.apm.server.storage.spi.JvmMetricStorage;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * JVM 指标查询 REST API
 */
@RestController
@RequestMapping("/api/metrics")
@CrossOrigin(origins = "*")
public class JvmMetricQueryController {

    private final JvmMetricStorage storage;

    public JvmMetricQueryController(JvmMetricStorage storage) {
        this.storage = storage;
    }

    /**
     * 查询 JVM 指标时间序列
     * GET /api/metrics?start=xxx&end=xxx&service=xxx&name=jvm.memory.heap.used&limit=500&offset=0
     */
    @GetMapping
    public ResponseEntity<Map<String, Object>> listMetrics(
            @RequestParam long start,
            @RequestParam long end,
            @RequestParam(required = false) String service,
            @RequestParam(required = false) String name,
            @RequestParam(defaultValue = "500") int limit,
            @RequestParam(defaultValue = "0") int offset) {

        List<JvmMetricDTO> metrics = storage.queryMetrics(start, end, service, name, limit, offset);
        long total = storage.countMetrics(start, end, service, name);

        Map<String, Object> result = new HashMap<>();
        result.put("metrics", metrics);
        result.put("total", total);
        return ResponseEntity.ok(result);
    }

    /**
     * 查询出现过 JVM 指标的服务名列表
     * GET /api/metrics/services
     */
    @GetMapping("/services")
    public ResponseEntity<List<String>> services() {
        return ResponseEntity.ok(storage.listServices());
    }
}