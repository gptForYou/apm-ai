package com.apm.server.diagnose;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Arthas 诊断 REST API
 * <ul>
 *   <li>POST /api/diagnose —— 触发一次诊断（直接命令或按 traceId 自动定位）</li>
 *   <li>GET /api/diagnose?limit=20 —— 诊断记录列表</li>
 *   <li>GET /api/diagnose/{id} —— 单条诊断详情</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/diagnose")
@CrossOrigin(origins = "*")
public class ArthasDiagnoseController {

    private final ArthasDiagnoseService diagnoseService;

    public ArthasDiagnoseController(ArthasDiagnoseService diagnoseService) {
        this.diagnoseService = diagnoseService;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> trigger(@RequestBody DiagnoseRequest request) {
        DiagnoseResult result;
        boolean hasCommand = request.getCommand() != null && !request.getCommand().trim().isEmpty();
        boolean hasTraceId = request.getTraceId() != null && !request.getTraceId().trim().isEmpty();

        if (!hasCommand && !hasTraceId) {
            return ResponseEntity.badRequest().body(error("必须提供 command 或 traceId"));
        }

        if (hasCommand) {
            result = diagnoseService.run(request.getCommand(), request.getServiceName(),
                    request.getInstanceId(), request.getTraceId(), request.getReason(),
                    request.getTargetClass(), request.getTargetMethod());
        } else {
            String reason = request.getReason() == null ? ArthasDiagnoseService.REASON_SLOW : request.getReason();
            result = diagnoseService.runForTrace(request.getTraceId(), reason);
        }

        Map<String, Object> resp = new HashMap<>();
        resp.put("id", result.getId());
        resp.put("state", result.getState());
        resp.put("command", result.getCommand());
        resp.put("summary", result.getSummary());
        resp.put("createdAt", result.getCreatedAt());
        resp.put("traceId", result.getTraceId());
        resp.put("detail", "/api/diagnose/" + result.getId());
        return ResponseEntity.ok(resp);
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(@RequestParam(defaultValue = "50") int limit,
                                                    @RequestParam(required = false) String traceId) {
        List<DiagnoseResult> results = diagnoseService.list(limit, traceId);
        Map<String, Object> resp = new HashMap<>();
        resp.put("total", results.size());
        resp.put("diagnoses", results);
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/instances")
    public ResponseEntity<Map<String, Object>> instances() {
        List<ArthasInstanceRegistry.InstanceInfo> instances = diagnoseService.listInstances();
        Map<String, Object> resp = new HashMap<>();
        resp.put("total", instances.size());
        resp.put("instances", instances);
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/{id}")
    public ResponseEntity<DiagnoseResult> detail(@PathVariable String id) {
        DiagnoseResult result = diagnoseService.get(id);
        if (result == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(result);
    }

    private Map<String, Object> error(String message) {
        Map<String, Object> m = new HashMap<>();
        m.put("error", message);
        return m;
    }
}
