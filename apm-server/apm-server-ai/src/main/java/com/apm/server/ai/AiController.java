package com.apm.server.ai;

import com.apm.server.ai.dto.AiAnalysisRequest;
import com.apm.server.ai.dto.AiAnalysisResponse;
import com.apm.server.ai.dto.ConversationRequest;
import com.apm.server.ai.dto.ConversationResponse;
import com.apm.server.storage.spi.LogStorage;
import com.apm.server.storage.spi.TraceStorage;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * AI analysis REST API.
 * Only available when apm.ai.enabled=true.
 */
@RestController
@RequestMapping("/api/ai")
@CrossOrigin(origins = "*")
@ConditionalOnProperty(prefix = "apm.ai", name = "enabled", havingValue = "true")
public class AiController {

    private final LogAnalyzer logAnalyzer;
    private final ConversationQueryEngine conversationEngine;
    private final LlmClient llmClient;
    private final AiProperties props;
    private final AiTokenUsageService tokenUsageService;

    public AiController(LogAnalyzer logAnalyzer, ConversationQueryEngine conversationEngine,
                        LlmClient llmClient, AiProperties props,
                        AiTokenUsageService tokenUsageService) {
        this.logAnalyzer = logAnalyzer;
        this.conversationEngine = conversationEngine;
        this.llmClient = llmClient;
        this.props = props;
        this.tokenUsageService = tokenUsageService;
    }

    /**
     * Analyze error logs and get AI-powered root cause + fix suggestions.
     * POST /api/ai/analyze
     */
    @PostMapping("/analyze")
    public ResponseEntity<Map<String, Object>> analyze(@RequestBody AiAnalysisRequest request) {
        Map<String, Object> result = new HashMap<>();
        if (!props.isEnabled()) {
            result.put("error", "AI engine is disabled. Set apm.ai.enabled=true in application.yml.");
            return ResponseEntity.ok(result);
        }
        try {
            AiAnalysisResponse response = logAnalyzer.analyze(request);
            result.put("rootCause", response.getRootCause());
            result.put("suggestions", response.getSuggestions());
            result.put("errorClusters", response.getErrorClusters());
            result.put("totalErrors", response.getTotalErrors());
            result.put("model", response.getModel());
            result.put("cached", response.isCached());
            result.put("agentUsed", response.isAgentUsed());
            result.put("toolCallCount", response.getToolCallCount());
            result.put("steps", response.getSteps());
            result.put("evidence", response.getEvidence());
            result.put("tokenUsage", response.getTokenUsage());
            return ResponseEntity.ok(result);
        } catch (LlmException e) {
            result.put("error", "LLM request failed: " + e.getMessage());
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            result.put("error", "Analysis failed: " + e.getMessage());
            return ResponseEntity.ok(result);
        }
    }

    /**
     * Conversational query: natural language → structured query → results.
     * POST /api/ai/query
     */
    @PostMapping("/query")
    public ResponseEntity<Map<String, Object>> query(@RequestBody ConversationRequest request) {
        Map<String, Object> result = new HashMap<>();
        if (!props.isEnabled()) {
            result.put("error", "AI engine is disabled. Set apm.ai.enabled=true in application.yml.");
            return ResponseEntity.ok(result);
        }
        try {
            ConversationResponse response = conversationEngine.query(request);
            result.put("answer", response.getAnswer());
            result.put("queryType", response.getQueryType());
            result.put("queryParams", response.getQueryParams());
            result.put("data", response.getData());
            result.put("total", response.getTotal());
            result.put("model", response.getModel());
            result.put("cached", response.isCached());
            result.put("tokenUsage", response.getTokenUsage());
            return ResponseEntity.ok(result);
        } catch (LlmException e) {
            result.put("error", "LLM request failed: " + e.getMessage());
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            result.put("error", "Query failed: " + e.getMessage());
            return ResponseEntity.ok(result);
        }
    }

    /**
     * Test LLM connectivity.
     * GET /api/ai/test
     */
    @GetMapping("/test")
    public ResponseEntity<Map<String, Object>> test() {
        Map<String, Object> result = new HashMap<>();
        if (!props.isEnabled()) {
            result.put("enabled", false);
            result.put("message", "AI engine is disabled.");
            return ResponseEntity.ok(result);
        }
        result.put("enabled", true);
        result.put("model", props.getLlm().getModel());
        result.put("endpoint", props.getLlm().getEndpoint());
        boolean connected = llmClient.testConnection();
        result.put("connected", connected);
        result.put("cacheEntries", tokenUsageService.cacheEntries());
        return ResponseEntity.ok(result);
    }

    /**
     * Token usage statistics for AI analysis / query / fix requests.
     * GET /api/ai/token-stats?limit=50
     */
    @GetMapping("/token-stats")
    public ResponseEntity<Map<String, Object>> tokenStats(
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return ResponseEntity.ok(tokenUsageService.stats(limit));
    }
}
