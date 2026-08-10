package com.apm.server.query;

import com.apm.common.model.TopologyDTO;
import com.apm.server.topology.TopologyAnalyzer;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 拓扑查询 REST API
 */
@RestController
@RequestMapping("/api/topology")
@CrossOrigin(origins = "*")
public class TopologyQueryController {

    private final TopologyAnalyzer topologyAnalyzer;

    public TopologyQueryController(TopologyAnalyzer topologyAnalyzer) {
        this.topologyAnalyzer = topologyAnalyzer;
    }

    /**
     * 获取服务拓扑图
     * GET /api/topology?duration=3600000
     * duration: 时间窗口（毫秒），默认 1 小时
     */
    @GetMapping
    public ResponseEntity<TopologyDTO> getTopology(
            @RequestParam(defaultValue = "3600000") long duration) {
        TopologyDTO topology = topologyAnalyzer.buildTopology(duration);
        return ResponseEntity.ok(topology);
    }
}
