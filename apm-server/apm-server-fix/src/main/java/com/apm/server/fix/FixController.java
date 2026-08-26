package com.apm.server.fix;

import com.apm.server.fix.dto.FixProposal;
import com.apm.server.fix.dto.FixResult;
import com.apm.server.fix.CodeAgentService.TraceContext;
import com.apm.server.storage.spi.TraceStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;

import java.io.File;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * AI 修复 REST API
 */
@RestController
@RequestMapping("/api/ai/fix")
@CrossOrigin(origins = "*")
@ConditionalOnProperty(prefix = "apm.fix", name = "enabled", havingValue = "true")
public class FixController {

    private static final Logger log = LoggerFactory.getLogger(FixController.class);

    private final CodeAgentService codeAgent;
    private final FixPipeline pipeline;
    private final TraceStorage traceStorage;

    /** 提案存储 */
    private final ConcurrentHashMap<String, FixProposal> proposals = new ConcurrentHashMap<>();
    private final AtomicLong idGen = new AtomicLong();

    public FixController(CodeAgentService codeAgent, FixPipeline pipeline, TraceStorage traceStorage) {
        this.codeAgent = codeAgent;
        this.pipeline = pipeline;
        this.traceStorage = traceStorage;
    }

    /**
     * 提交修复请求 → 返回修复方案（同步分析）
     */
    @PostMapping("/propose")
    public Map<String, Object> propose(@RequestBody Map<String, String> req) {
        Map<String, Object> resp = new LinkedHashMap<>();
        try {
            String traceId = req.get("traceId");
            String operationName = req.get("operationName");
            String errorMessage = req.get("errorMessage");
            String errorStack = req.get("errorStack");
            String aiAnalysis = req.get("aiAnalysis");
            String repoUrl = req.get("repoUrl");
            String branch = req.getOrDefault("branch", "main");

            if (traceId == null || traceId.isEmpty()) {
                resp.put("success", false);
                resp.put("message", "traceId is required");
                return resp;
            }

            // 构建链路上下文
            TraceContext traceCtx = new TraceContext();
            traceCtx.setTraceId(traceId);
            traceCtx.setOperationName(operationName != null ? operationName : "");
            traceCtx.setErrorMessage(errorMessage);
            traceCtx.setErrorStack(errorStack);
            traceCtx.setAiAnalysis(aiAnalysis);

            // 如果前端没传 operationName，从 trace 存储中获取
            if (traceCtx.getOperationName().isEmpty()) {
                com.apm.common.model.TraceDTO traceDto = traceStorage.getTrace(traceId);
                if (traceDto != null && traceDto.getSpans() != null) {
                    for (com.apm.common.model.SpanDTO span : traceDto.getSpans()) {
                        if ("ENTRY".equalsIgnoreCase(span.getSpanType())) {
                            traceCtx.setOperationName(span.getOperationName());
                            break;
                        }
                    }
                }
            }

            if (repoUrl == null || repoUrl.isEmpty()) {
                resp.put("success", false);
                resp.put("message", "repoUrl is required");
                return resp;
            }

            // 确保仓库可用
            File repoDir;
            try {
                repoDir = ensureRepo(repoUrl, branch);
            } catch (Exception e) {
                resp.put("success", false);
                resp.put("message", "仓库操作失败: " + e.getMessage());
                return resp;
            }

            List<CodeAgentService.CodeContext> codeContexts = codeAgent.locateCode(repoDir, traceCtx);
            if (codeContexts.isEmpty()) {
                resp.put("success", false);
                resp.put("message", "未能在仓库中定位到相关源代码");
                return resp;
            }

            FixProposal proposal = codeAgent.analyzeAndFix(codeContexts, traceCtx);
            String proposalId = "fix-" + idGen.incrementAndGet();
            proposal.setProposalId(proposalId);
            proposals.put(proposalId, proposal);

            resp.put("success", true);
            resp.put("proposalId", proposalId);
            resp.put("proposal", proposal);
            return resp;

        } catch (Exception e) {
            log.error("[Fix] Propose failed: {}", e.getMessage(), e);
            resp.put("success", false);
            resp.put("message", "分析失败: " + e.getMessage());
            return resp;
        }
    }

    /**
     * 查询修复方案
     */
    @GetMapping("/{proposalId}")
    public Map<String, Object> getProposal(@PathVariable String proposalId) {
        Map<String, Object> resp = new LinkedHashMap<>();
        FixProposal proposal = proposals.get(proposalId);
        if (proposal == null) {
            resp.put("success", false);
            resp.put("message", "Proposal not found");
            return resp;
        }
        resp.put("success", true);
        resp.put("proposal", proposal);

        // 附带执行结果（如果有）
        FixResult result = pipeline.getResult(proposalId);
        if (result != null) {
            resp.put("result", result);
        }
        return resp;
    }

    /**
     * 确认修复 → 触发流水线执行
     */
    @PostMapping("/{proposalId}/confirm")
    public Map<String, Object> confirm(@PathVariable String proposalId, @RequestBody Map<String, String> req) {
        Map<String, Object> resp = new LinkedHashMap<>();
        FixProposal proposal = proposals.get(proposalId);
        if (proposal == null) {
            resp.put("success", false);
            resp.put("message", "Proposal not found");
            return resp;
        }

        String repoUrl = req.get("repoUrl");
        String branch = req.getOrDefault("branch", "main");

        if (repoUrl == null || repoUrl.isEmpty()) {
            resp.put("success", false);
            resp.put("message", "repoUrl is required");
            return resp;
        }

        proposal.setStatus("CONFIRMED");

        // 异步执行修复流水线
        pipeline.executeAsync(proposalId, proposal, repoUrl, branch);

        resp.put("success", true);
        resp.put("message", "修复已提交执行");
        resp.put("proposalId", proposalId);
        return resp;
    }

    /**
     * 取消修复
     */
    @PostMapping("/{proposalId}/cancel")
    public Map<String, Object> cancel(@PathVariable String proposalId) {
        Map<String, Object> resp = new LinkedHashMap<>();
        FixProposal proposal = proposals.get(proposalId);
        if (proposal == null) {
            resp.put("success", false);
            resp.put("message", "Proposal not found");
            return resp;
        }
        proposal.setStatus("CANCELLED");
        resp.put("success", true);
        resp.put("message", "修复已取消");
        return resp;
    }

    /**
     * 查询修复执行状态
     */
    @GetMapping("/{proposalId}/status")
    public Map<String, Object> status(@PathVariable String proposalId) {
        Map<String, Object> resp = new LinkedHashMap<>();
        FixResult result = pipeline.getResult(proposalId);
        if (result == null) {
            resp.put("success", false);
            resp.put("message", "No execution found");
            return resp;
        }
        resp.put("success", true);
        resp.put("result", result);
        return resp;
    }

    /**
     * 辅助方法：确保仓库就绪
     */
    private File ensureRepo(String repoUrl, String branch) throws Exception {
        File cacheDir = new File("./git-cache");
        cacheDir.mkdirs();
        String repoName = repoUrl.replaceAll(".*[/\\\\]", "").replaceAll("\\.git$", "");
        File repoDir = new File(cacheDir, repoName);

        if (repoDir.exists() && new File(repoDir, ".git").isDirectory()) {
            try {
                ProcessBuilder pb = new ProcessBuilder("bash", "-c", "git pull --ff-only");
                pb.directory(repoDir);
                pb.redirectErrorStream(true);
                Process p = pb.start();
                p.waitFor(30, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception e) {
                log.warn("[Fix] Pull failed: {}", e.getMessage());
            }
            return repoDir;
        }

        // clone
        ProcessBuilder pb = new ProcessBuilder("bash", "-c",
                "git clone --depth 1 " + repoUrl + " " + repoDir.getAbsolutePath());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String output = new String(p.getInputStream().readAllBytes());
        boolean ok = p.waitFor(60, java.util.concurrent.TimeUnit.SECONDS);
        if (!ok || p.exitValue() != 0) {
            throw new RuntimeException("Clone failed: " + output);
        }
        return repoDir;
    }
}
