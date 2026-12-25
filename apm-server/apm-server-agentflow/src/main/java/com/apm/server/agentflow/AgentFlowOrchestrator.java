package com.apm.server.agentflow;

import com.apm.common.model.SpanDTO;
import com.apm.common.model.TraceDTO;
import com.apm.server.ai.LogAnalyzer;
import com.apm.server.ai.dto.AiAnalysisRequest;
import com.apm.server.ai.dto.AiAnalysisResponse;
import com.apm.server.ai.dto.TokenUsage;
import com.apm.server.fix.CodeAgentService;
import com.apm.server.fix.FixPipeline;
import com.apm.server.fix.FixProperties;
import com.apm.server.fix.GitService;
import com.apm.server.fix.dto.FixProposal;
import com.apm.server.fix.dto.FixResult;
import com.apm.server.storage.spi.TraceStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Phase A Multi-Agent 编排器：分析 -> 代码定位 -> 补丁提案 -> （确认/自动）执行。
 *
 * <p>只负责编排与状态；补丁应用、构建、commit/push 仍由 FixPipeline 执行。</p>
 */
@Component
@ConditionalOnProperty(prefix = "apm.fix", name = "enabled", havingValue = "true")
public class AgentFlowOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(AgentFlowOrchestrator.class);

    private final LogAnalyzer logAnalyzer;
    private final TraceStorage traceStorage;
    private final GitService gitService;
    private final CodeAgentService codeAgentService;
    private final FixPipeline fixPipeline;
    private final FixProperties fixProperties;
    private final String stage;

    private final ConcurrentHashMap<String, AgentRun> runs = new ConcurrentHashMap<>();

    public AgentFlowOrchestrator(LogAnalyzer logAnalyzer,
                                 TraceStorage traceStorage,
                                 GitService gitService,
                                 CodeAgentService codeAgentService,
                                 FixPipeline fixPipeline,
                                 FixProperties fixProperties,
                                 @Value("${apm.ai.autonomy.stage:readonly}") String stage) {
        this.logAnalyzer = logAnalyzer;
        this.traceStorage = traceStorage;
        this.gitService = gitService;
        this.codeAgentService = codeAgentService;
        this.fixPipeline = fixPipeline;
        this.fixProperties = fixProperties;
        this.stage = stage == null ? "readonly" : stage.trim();
    }

    public AgentRun createRun(AgentRunRequest request) {
        if (!isEnabledStage()) {
            throw new IllegalStateException("Multi-Agent 仅在 confirm-fix/auto-fix/autonomous 阶段启用");
        }
        if (request == null || (request.getTraceId() == null && request.getOperationName() == null)) {
            throw new IllegalArgumentException("traceId 或 operationName 至少提供一个");
        }
        String runId = "agent-run-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        AgentRun run = new AgentRun(runId, request.getTraceId(), stage, "QUEUED");
        runs.put(runId, run);
        Thread worker = new Thread(() -> executeRun(run, request), "agentflow-" + runId);
        worker.setDaemon(true);
        worker.start();
        return run;
    }

    public AgentRun getRun(String runId) {
        AgentRun run = runs.get(runId);
        if (run != null && run.getFixResult() != null) {
            run.setStatus(run.getFixResult().getStatus());
            if (run.getEndTime() == 0) {
                run.setEndTime(run.getFixResult().getEndTime());
            }
        }
        return run;
    }

    public AgentRun approve(String runId) {
        AgentRun run = requireRun(runId);
        if (!"AWAITING_APPROVAL".equals(run.getStatus())) {
            throw new IllegalStateException("当前运行不处于待确认状态: " + run.getStatus());
        }
        Thread worker = new Thread(() -> executeFix(run), "agentflow-fix-" + runId);
        worker.setDaemon(true);
        worker.start();
        return run;
    }

    public AgentRun cancel(String runId) {
        AgentRun run = requireRun(runId);
        if ("EXECUTING".equals(run.getStatus()) || "COMPILING".equals(run.getStatus())
                || "PUSHING".equals(run.getStatus())) {
            throw new IllegalStateException("修复执行中，无法取消");
        }
        run.setStatus("CANCELLED");
        run.setEndTime(System.currentTimeMillis());
        return run;
    }

    private void executeRun(AgentRun run, AgentRunRequest request) {
        long start = System.currentTimeMillis();
        try {
            if (isCancelled(run)) {
                return;
            }
            run.setStatus("ANALYZING");
            run.setCurrentNode("IncidentAnalystAgent");
            AiAnalysisResponse analysis = analyze(request);
            run.setAnalysis(analysis);
            addStep(run, "IncidentAnalystAgent", "analyze", true,
                    analysis == null ? "no analysis" : truncate(analysis.getRootCause(), 500),
                    analysis == null ? TokenUsage.zero() : analysis.getTokenUsage(), start);

            if (isCancelled(run)) {
                return;
            }
            String repoUrl = fixProperties.getGit().getRepoUrl();
            if (repoUrl == null || repoUrl.trim().isEmpty()) {
                throw new IllegalStateException("apm.fix.git.repo-url 未配置");
            }
            String branch = fixProperties.getGit().getDefaultBranch();
            if (branch == null || branch.trim().isEmpty()) {
                branch = "main";
            }

            run.setStatus("LOCATING");
            run.setCurrentNode("CodeNavigatorAgent");
            long locateStart = System.currentTimeMillis();
            File repoDir = gitService.ensureRepository(repoUrl, branch);
            CodeAgentService.TraceContext traceContext = buildTraceContext(request, analysis);
            List<CodeAgentService.CodeContext> contexts = codeAgentService.locateCode(repoDir, traceContext);
            if (contexts == null || contexts.isEmpty()) {
                throw new IllegalStateException("未能在仓库中定位到相关源代码");
            }
            run.setCodeContexts(contexts);
            addStep(run, "CodeNavigatorAgent", "locateCode", true,
                    "found " + contexts.size() + " file(s)", TokenUsage.zero(),
                    locateStart);

            if (isCancelled(run)) {
                return;
            }
            run.setStatus("PATCHING");
            run.setCurrentNode("PatchAuthorAgent");
            long patchStart = System.currentTimeMillis();
            FixProposal proposal = codeAgentService.analyzeAndFix(contexts, traceContext);
            if (proposal == null || "FAILED".equalsIgnoreCase(proposal.getStatus())) {
                throw new IllegalStateException(proposal == null
                        ? "补丁生成失败" : proposal.getErrorMessage());
            }
            String proposalId = "agent-fix-" + run.getRunId();
            proposal.setProposalId(proposalId);
            run.setProposal(proposal);
            run.setTotalUsage(mergeUsage(analysis == null ? null : analysis.getTokenUsage(),
                    proposal.getTokenUsage()));
            addStep(run, "PatchAuthorAgent", "propose", true,
                    truncate(proposal.getSummary(), 500), proposal.getTokenUsage(),
                    patchStart);

            if (isConfirmFixStage()) {
                proposal.setStatus("PROPOSED");
                run.setStatus("AWAITING_APPROVAL");
                run.setCurrentNode("AwaitingApproval");
                log.info("[AgentFlow] run={} waiting for approval, proposal={}", run.getRunId(), proposalId);
                return;
            }

            // auto-fix / autonomous：自动进入确定性 FixPipeline
            proposal.setStatus("CONFIRMED");
            executeFix(run);
        } catch (Exception e) {
            log.warn("[AgentFlow] run={} failed: {}", run.getRunId(), e.getMessage());
            run.setStatus("FAILED");
            run.setError(truncate(e.getMessage(), 500));
            run.setEndTime(System.currentTimeMillis());
        }
    }

    private void executeFix(AgentRun run) {
        if (run.getProposal() == null) {
            run.setStatus("FAILED");
            run.setError("proposal is null");
            run.setEndTime(System.currentTimeMillis());
            return;
        }
        run.setStatus("EXECUTING");
        run.setCurrentNode("FixPipeline");
        long start = System.currentTimeMillis();
        try {
            FixResult result = fixPipeline.execute(run.getProposal().getProposalId(),
                    run.getProposal(), fixProperties.getGit().getRepoUrl(),
                    fixProperties.getGit().getDefaultBranch());
            run.setFixResult(result);
            run.setStatus(result.getStatus());
            run.setEndTime(result.getEndTime() > 0 ? result.getEndTime() : System.currentTimeMillis());
            addStep(run, "FixPipeline", "execute", "SUCCESS".equals(result.getStatus()),
                    truncate(result.getCommitMessage() == null ? result.getStatus()
                            : result.getCommitMessage(), 500), TokenUsage.zero(),
                    start);
        } catch (Exception e) {
            log.warn("[AgentFlow] run={} fix failed: {}", run.getRunId(), e.getMessage());
            run.setStatus("FAILED");
            run.setError(truncate(e.getMessage(), 500));
            run.setEndTime(System.currentTimeMillis());
        }
    }

    private AiAnalysisResponse analyze(AgentRunRequest request) {
        AiAnalysisRequest analysisRequest = new AiAnalysisRequest();
        analysisRequest.setService(request.getService());
        analysisRequest.setKeyword(request.getKeyword());
        long now = System.currentTimeMillis();
        analysisRequest.setStartTime(request.getStartTime() == null || request.getStartTime().isEmpty()
                ? String.valueOf(now - 3_600_000L) : request.getStartTime());
        analysisRequest.setEndTime(request.getEndTime() == null || request.getEndTime().isEmpty()
                ? String.valueOf(now) : request.getEndTime());

        TraceDTO trace = loadTrace(request.getTraceId());
        if (trace != null) {
            if (analysisRequest.getService() == null || analysisRequest.getService().isEmpty()) {
                analysisRequest.setService(trace.getServiceName());
            }
            if (request.getOperationName() == null || request.getOperationName().isEmpty()) {
                for (SpanDTO span : trace.getSpans() == null ? List.<SpanDTO>of() : trace.getSpans()) {
                    if ("ENTRY".equalsIgnoreCase(span.getSpanType())) {
                        request.setOperationName(span.getOperationName());
                        break;
                    }
                }
            }
        }
        return logAnalyzer.analyze(analysisRequest);
    }

    private CodeAgentService.TraceContext buildTraceContext(AgentRunRequest request, AiAnalysisResponse analysis) {
        CodeAgentService.TraceContext context = new CodeAgentService.TraceContext();
        context.setTraceId(request.getTraceId());
        context.setOperationName(request.getOperationName() == null ? "" : request.getOperationName());
        context.setErrorMessage(request.getErrorMessage());
        context.setErrorStack(request.getErrorStack());
        context.setAiAnalysis(analysis == null ? null : analysis.getRootCause());
        return context;
    }

    private TraceDTO loadTrace(String traceId) {
        if (traceId == null || traceId.isEmpty()) {
            return null;
        }
        try {
            return traceStorage.getTrace(traceId);
        } catch (Exception e) {
            log.debug("[AgentFlow] trace lookup failed: {}", e.getMessage());
            return null;
        }
    }

    private void addStep(AgentRun run, String agent, String action, boolean success,
                         String summary, TokenUsage usage, long startMs) {
        AgentStep step = new AgentStep();
        step.setSeq(run.getSteps().size() + 1);
        step.setAgent(agent);
        step.setAction(action);
        step.setSuccess(success);
        step.setSummary(truncate(summary, 500));
        step.setTokenUsage(usage == null ? TokenUsage.zero() : usage);
        step.setDurationMs(Math.max(0, System.currentTimeMillis() - startMs));
        run.getSteps().add(step);
    }

    private AgentRun requireRun(String runId) {
        AgentRun run = runs.get(runId);
        if (run == null) {
            throw new IllegalArgumentException("run not found: " + runId);
        }
        return run;
    }

    private boolean isEnabledStage() {
        return isConfirmFixStage() || isAutoFixStage();
    }

    private boolean isConfirmFixStage() {
        return "confirm-fix".equals(stage);
    }

    private boolean isAutoFixStage() {
        return "auto-fix".equals(stage) || "autonomous".equals(stage);
    }

    private boolean isCancelled(AgentRun run) {
        return "CANCELLED".equals(run.getStatus());
    }

    private static TokenUsage mergeUsage(TokenUsage a, TokenUsage b) {
        TokenUsage total = TokenUsage.zero();
        total.add(a);
        total.add(b);
        return total;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max) + "...";
    }
}
