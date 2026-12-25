package com.apm.server.agentflow;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Phase A Multi-Agent API。
 *
 * <p>仅在 apm.fix.enabled=true（confirm-fix/auto-fix/autonomous）时注册；
 * readonly/off 阶段不提供该入口。</p>
 */
@RestController
@RequestMapping("/api/ai/agent")
@CrossOrigin(origins = "*")
@ConditionalOnProperty(prefix = "apm.fix", name = "enabled", havingValue = "true")
public class AgentFlowController {

    private final AgentFlowOrchestrator orchestrator;

    public AgentFlowController(AgentFlowOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @PostMapping("/runs")
    public ResponseEntity<Map<String, Object>> createRun(@RequestBody AgentRunRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        try {
            AgentRun run = orchestrator.createRun(request);
            body.put("success", true);
            body.put("run", run);
            return ResponseEntity.ok(body);
        } catch (Exception e) {
            body.put("success", false);
            body.put("message", e.getMessage());
            return ResponseEntity.badRequest().body(body);
        }
    }

    @GetMapping("/runs/{runId}")
    public ResponseEntity<Map<String, Object>> getRun(@PathVariable String runId) {
        Map<String, Object> body = new LinkedHashMap<>();
        AgentRun run = orchestrator.getRun(runId);
        if (run == null) {
            body.put("success", false);
            body.put("message", "run not found");
            return ResponseEntity.notFound().build();
        }
        body.put("success", true);
        body.put("run", run);
        return ResponseEntity.ok(body);
    }

    @PostMapping("/runs/{runId}/approve")
    public ResponseEntity<Map<String, Object>> approve(@PathVariable String runId) {
        Map<String, Object> body = new LinkedHashMap<>();
        try {
            body.put("success", true);
            body.put("run", orchestrator.approve(runId));
            return ResponseEntity.ok(body);
        } catch (Exception e) {
            body.put("success", false);
            body.put("message", e.getMessage());
            return ResponseEntity.badRequest().body(body);
        }
    }

    @PostMapping("/runs/{runId}/cancel")
    public ResponseEntity<Map<String, Object>> cancel(@PathVariable String runId) {
        Map<String, Object> body = new LinkedHashMap<>();
        try {
            body.put("success", true);
            body.put("run", orchestrator.cancel(runId));
            return ResponseEntity.ok(body);
        } catch (Exception e) {
            body.put("success", false);
            body.put("message", e.getMessage());
            return ResponseEntity.badRequest().body(body);
        }
    }
}
