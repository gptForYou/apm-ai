package com.apm.server.fix;

import com.apm.server.fix.dto.FixProposal;
import com.apm.server.fix.dto.FixResult;
import com.apm.server.fix.CodeAgentService.TraceContext;
import com.apm.server.storage.spi.TraceStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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
    private final GitService gitService;
    private final TraceStorage traceStorage;
    private final FixProperties props;

    /** 当前 AI 自动化阶段：off / readonly / confirm-fix / auto-fix / autonomous */
    @Value("${apm.ai.autonomy.stage:readonly}")
    private String autonomyStage;

    /** 提案存储 */
    private final ConcurrentHashMap<String, FixProposal> proposals = new ConcurrentHashMap<>();
    private final AtomicLong idGen = new AtomicLong();

    public FixController(CodeAgentService codeAgent, FixPipeline pipeline,
                         GitService gitService, TraceStorage traceStorage, FixProperties props) {
        this.codeAgent = codeAgent;
        this.pipeline = pipeline;
        this.gitService = gitService;
        this.traceStorage = traceStorage;
        this.props = props;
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

            if (traceId == null || traceId.isEmpty()) {
                resp.put("success", false);
                resp.put("message", "traceId is required");
                return resp;
            }

            // 仓库地址与默认分支只允许来自服务端配置，忽略请求中的 repoUrl/branch
            String repoUrl = props.getGit().getRepoUrl();
            String branch = props.getGit().getDefaultBranch();
            if (repoUrl == null || repoUrl.trim().isEmpty()) {
                resp.put("success", false);
                resp.put("message", "AI 修复仓库地址未配置（请设置 apm.fix.git.repo-url 或系统设置中的仓库地址并重启）");
                return resp;
            }
            if (branch == null || branch.trim().isEmpty()) {
                branch = "main";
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
            if ("FAILED".equalsIgnoreCase(proposal.getStatus())) {
                resp.put("success", false);
                resp.put("message", proposal.getErrorMessage() != null
                        ? proposal.getErrorMessage() : "AI 修复方案解析失败");
                return resp;
            }
            String proposalId = "fix-" + idGen.incrementAndGet();
            proposal.setProposalId(proposalId);
            proposals.put(proposalId, proposal);

            // 阶段 3/4（自动修复 / 完全自主）：生成方案后直接进入执行流水线，无需人工确认
            boolean autoApply = isAutoApplyStage();
            if (autoApply) {
                proposal.setStatus("CONFIRMED");
                pipeline.executeAsync(proposalId, proposal, repoUrl, branch);
                log.info("[Fix] Auto-applied proposal {} under autonomy stage '{}'", proposalId, autonomyStage);
            }

            resp.put("success", true);
            resp.put("proposalId", proposalId);
            resp.put("proposal", proposal);
            resp.put("autoApplied", autoApply);
            if (autoApply) {
                resp.put("message", "修复方案已生成并自动提交执行");
            }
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
     * 确认修复 → 触发流水线执行（可携带用户编辑后的 changes）
     */
    @PostMapping("/{proposalId}/confirm")
    public Map<String, Object> confirm(@PathVariable String proposalId,
                                       @RequestBody(required = false) Map<String, Object> req) {
        Map<String, Object> resp = new LinkedHashMap<>();
        FixProposal proposal = proposals.get(proposalId);
        if (proposal == null) {
            resp.put("success", false);
            resp.put("message", "Proposal not found");
            return resp;
        }

        FixResult existingResult = pipeline.getResult(proposalId);
        if (existingResult != null && isRunning(existingResult.getStatus())) {
            resp.put("success", false);
            resp.put("message", "修复正在执行中，请勿重复确认");
            return resp;
        }

        // 仓库地址与分支只使用服务端配置
        String repoUrl = props.getGit().getRepoUrl();
        String branch = props.getGit().getDefaultBranch();
        if (repoUrl == null || repoUrl.trim().isEmpty()) {
            resp.put("success", false);
            resp.put("message", "AI 修复仓库地址未配置");
            return resp;
        }
        if (branch == null || branch.trim().isEmpty()) {
            branch = "main";
        }

        // 若前端携带了用户编辑后的变更，校验并覆盖内存提案中的 changes
        if (req != null && req.containsKey("changes")) {
            try {
                List<FixProposal.CodeChange> changes = parseChanges(req.get("changes"));
                if (changes == null || changes.isEmpty()) {
                    resp.put("success", false);
                    resp.put("message", "修复变更不能为空");
                    return resp;
                }
                proposal.setChanges(changes);
            } catch (Exception e) {
                resp.put("success", false);
                resp.put("message", "修复变更格式错误: " + e.getMessage());
                return resp;
            }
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
        return gitService.ensureRepository(repoUrl, branch);
    }

    private boolean isRunning(String status) {
        return "EXECUTING".equals(status) || "COMPILING".equals(status) || "PUSHING".equals(status);
    }

    private boolean isAutoApplyStage() {
        String stage = autonomyStage == null ? "" : autonomyStage.trim();
        return "auto-fix".equals(stage) || "autonomous".equals(stage);
    }

    @SuppressWarnings("unchecked")
    private List<FixProposal.CodeChange> parseChanges(Object raw) {
        if (!(raw instanceof List)) {
            throw new IllegalArgumentException("changes 必须是数组");
        }
        List<FixProposal.CodeChange> changes = new ArrayList<>();
        for (Object item : (List<Object>) raw) {
            if (!(item instanceof Map)) {
                throw new IllegalArgumentException("change 项格式错误");
            }
            Map<String, Object> map = (Map<String, Object>) item;
            FixProposal.CodeChange change = new FixProposal.CodeChange();
            change.setFile(asString(map.get("file")));
            change.setLineStart(asInt(map.get("lineStart")));
            change.setLineEnd(asInt(map.get("lineEnd")));
            change.setDescription(asString(map.get("description")));
            change.setOriginalCode(asString(map.get("originalCode")));
            change.setFixedCode(asString(map.get("fixedCode")));
            change.setDiff(asString(map.get("diff")));
            if (change.getFile() == null || change.getFile().trim().isEmpty()) {
                throw new IllegalArgumentException("变更文件路径为空");
            }
            if (change.getFixedCode() == null || change.getFixedCode().isEmpty()) {
                throw new IllegalArgumentException("修复代码不能为空");
            }
            changes.add(change);
        }
        return changes;
    }

    private String asString(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private int asInt(Object value) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        if (value != null) {
            try {
                return Integer.parseInt(String.valueOf(value).trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }
}
