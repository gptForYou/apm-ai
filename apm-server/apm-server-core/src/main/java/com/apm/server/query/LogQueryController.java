package com.apm.server.query;

import com.apm.common.model.LogDTO;
import com.apm.server.storage.spi.LogStorage;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 日志查询 REST API
 */
@RestController
@RequestMapping("/api/logs")
@CrossOrigin(origins = "*")
public class LogQueryController {

    private final LogStorage storage;

    public LogQueryController(LogStorage storage) {
        this.storage = storage;
    }

    /**
     * 查询日志列表
     * GET /api/logs?start=xxx&end=xxx&service=xxx&level=ERROR&traceId=xxx&content=xxx&limit=100&offset=0
     */
    @GetMapping
    public ResponseEntity<Map<String, Object>> listLogs(
            @RequestParam long start,
            @RequestParam long end,
            @RequestParam(required = false) String service,
            @RequestParam(required = false) String level,
            @RequestParam(required = false) String traceId,
            @RequestParam(required = false) String content,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset) {

        List<LogDTO> logs = storage.queryLogs(start, end, service, level, traceId, content, limit, offset);
        long total = storage.countLogs(start, end, service, level, traceId, content);

        Map<String, Object> result = new HashMap<>();
        result.put("logs", logs);
        result.put("total", total);
        return ResponseEntity.ok(result);
    }
}
