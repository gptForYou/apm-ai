package com.apm.server.fix;

import com.apm.server.ai.AiTokenUsageService;
import com.apm.server.ai.LlmClient;
import com.apm.server.fix.dto.FixProposal;
import com.apm.server.fix.prompt.FixPromptTemplates;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 代码分析 Agent —— 定位问题代码、调用 LLM 生成修复方案
 */
public class CodeAgentService {

    private static final Logger log = LoggerFactory.getLogger(CodeAgentService.class);

    private final LlmClient llmClient;
    private final FixProperties props;
    private final AiTokenUsageService tokenUsageService;
    private final ObjectMapper mapper = new ObjectMapper();

    /** 匹配 Java 类的全限定名：com.xxx.xxx.ClassName */
    private static final Pattern FQCN_PATTERN = Pattern.compile("([a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)*\\.[A-Z][A-Za-z0-9_]*)");

    /** 匹配方法名（operationName 格式：ClassName.methodName） */
    private static final Pattern OP_NAME_PATTERN = Pattern.compile("([A-Z][A-Za-z0-9_]*)\\.([a-z][a-zA-Z0-9_]*)");

    public CodeAgentService(LlmClient llmClient, FixProperties props, AiTokenUsageService tokenUsageService) {
        this.llmClient = llmClient;
        this.props = props;
        this.tokenUsageService = tokenUsageService;
    }

    /**
     * 在仓库中定位问题文件并读取内容
     *
     * @param repoDir 仓库根目录
     * @param traceContext 链路上下文
     * @return 代码上下文列表
     */
    public List<CodeContext> locateCode(File repoDir, TraceContext traceContext) {
        List<CodeContext> contexts = new ArrayList<>();

        // 从 operationName 提取类名和方法名
        String operationName = traceContext.getOperationName();
        Matcher opMatcher = OP_NAME_PATTERN.matcher(operationName);

        if (opMatcher.find()) {
            String className = opMatcher.group(1);
            String methodName = opMatcher.group(2);

            // 搜索源文件
            String relativePath = classNameToPath(className);
            File sourceFile = findSourceFile(repoDir, relativePath);

            if (sourceFile != null && sourceFile.exists()) {
                try {
                    String content = Files.readString(sourceFile.toPath());
                    int relPathIdx = repoDir.toPath().relativize(sourceFile.toPath()).toString().length();
                    String relPath = repoDir.toPath().relativize(sourceFile.toPath()).toString();
                    contexts.add(new CodeContext(relPath, content, methodName, className));
                } catch (IOException e) {
                    log.warn("[CodeAgent] Failed to read {}: {}", sourceFile, e.getMessage());
                }
            }
        }

        // 如果从 operationName 定位不到，尝试从 errorMessage 和 stackTrace 搜索
        if (contexts.isEmpty()) {
            contexts = searchByStack(repoDir, traceContext);
        }

        return contexts;
    }

    /**
     * 调用 LLM 分析代码并生成修复方案
     */
    public FixProposal analyzeAndFix(List<CodeContext> codeContexts, TraceContext traceContext) {
        StringBuilder userMessage = new StringBuilder();

        userMessage.append("## 异常信息\n\n");
        if (traceContext.getErrorMessage() != null) {
            userMessage.append("错误消息：").append(traceContext.getErrorMessage()).append("\n\n");
        }
        if (traceContext.getErrorStack() != null) {
            userMessage.append("堆栈：\n```\n").append(traceContext.getErrorStack()).append("\n```\n\n");
        }
        if (traceContext.getAiAnalysis() != null) {
            userMessage.append("AI 分析结论：").append(traceContext.getAiAnalysis()).append("\n\n");
        }

        userMessage.append("## 相关源代码\n\n");
        for (CodeContext ctx : codeContexts) {
            userMessage.append("### 文件：").append(ctx.getFilePath()).append("\n");
            userMessage.append("### 类名：").append(ctx.getClassName()).append("\n");
            userMessage.append("### 方法：").append(ctx.getMethodName()).append("\n");
            userMessage.append("```java\n").append(ctx.getContent()).append("\n```\n\n");
        }

        userMessage.append("请分析以上代码中的问题，给出修复方案。");

        String prompt = codeContexts.size() > 1
                ? FixPromptTemplates.MULTI_FILE_ANALYSIS
                : FixPromptTemplates.FIX_ANALYSIS;

        log.info("[CodeAgent] Calling LLM: codeFiles={}, promptLen={}", codeContexts.size(), userMessage.length());

        long startMs = System.currentTimeMillis();
        LlmClient.ChatResult result = llmClient.chatWithUsage(prompt, userMessage.toString());
        FixProposal proposal = parseProposal(result.getContent(), traceContext);
        proposal.setTokenUsage(result.getUsage());
        tokenUsageService.record("fix", result.getModel(), result.getUsage(), false,
                System.currentTimeMillis() - startMs, traceContext.getTraceId());
        return proposal;
    }

    /**
     * 解析 LLM 响应为 FixProposal
     */
    private FixProposal parseProposal(String response, TraceContext traceContext) {
        try {
            // 提取 JSON 块（可能被 ```json ... ``` 包裹）
            String json = extractJson(response);

            JsonNode root = mapper.readTree(json);

            FixProposal proposal = new FixProposal();
            proposal.setTraceId(traceContext.getTraceId());
            proposal.setSummary(root.has("summary") ? root.get("summary").asText() : "AI 自动修复");
            proposal.setConfidence(root.has("confidence") ? root.get("confidence").asDouble() : 0.8);
            proposal.setStatus("PROPOSED");

            List<FixProposal.CodeChange> changes = new ArrayList<>();
            JsonNode changesNode = root.get("changes");
            if (changesNode != null && changesNode.isArray()) {
                for (JsonNode changeNode : changesNode) {
                    FixProposal.CodeChange change = new FixProposal.CodeChange();
                    change.setFile(changeNode.has("file") ? changeNode.get("file").asText() : "");
                    change.setLineStart(changeNode.has("lineStart") ? changeNode.get("lineStart").asInt() : 0);
                    change.setLineEnd(changeNode.has("lineEnd") ? changeNode.get("lineEnd").asInt() : 0);
                    change.setDescription(changeNode.has("description") ? changeNode.get("description").asText() : "");
                    change.setOriginalCode(changeNode.has("originalCode") ? changeNode.get("originalCode").asText() : "");
                    change.setFixedCode(changeNode.has("fixedCode") ? changeNode.get("fixedCode").asText() : "");
                    change.setDiff(changeNode.has("diff") ? changeNode.get("diff").asText() : "");
                    changes.add(change);
                }
            }
            proposal.setChanges(changes);

            return proposal;
        } catch (Exception e) {
            log.error("[CodeAgent] Failed to parse LLM response: {}", e.getMessage());
            FixProposal fallback = new FixProposal();
            fallback.setTraceId(traceContext.getTraceId());
            fallback.setSummary("LLM 响应解析失败");
            fallback.setConfidence(0);
            fallback.setStatus("FAILED");
            fallback.setErrorMessage("Failed to parse LLM response: " + e.getMessage());
            return fallback;
        }
    }

    /**
     * 从 LLM 响应中提取 JSON（处理 ```json 包裹的情况）
     */
    private String extractJson(String response) {
        String trimmed = response.trim();
        // 去掉 ```json ... ``` 包裹
        if (trimmed.startsWith("```json")) {
            trimmed = trimmed.substring(7);
        } else if (trimmed.startsWith("```")) {
            trimmed = trimmed.substring(3);
        }
        if (trimmed.endsWith("```")) {
            trimmed = trimmed.substring(0, trimmed.length() - 3);
        }
        return trimmed.trim();
    }

    /**
     * 类名转文件路径：com.apm.demo.controller.OrderController → com/apm/demo/controller/OrderController.java
     */
    private String classNameToPath(String className) {
        return className.replace('.', File.separatorChar) + ".java";
    }

    /**
     * 在仓库中查找源文件
     */
    private File findSourceFile(File repoDir, String relativePath) {
        // 先尝试 src/main/java/ 下
        File srcMain = new File(repoDir, "src/main/java/" + relativePath);
        if (srcMain.exists()) return srcMain;

        // 尝试直接路径
        File direct = new File(repoDir, relativePath);
        if (direct.exists()) return direct;

        // 递归搜索文件名
        String fileName = new File(relativePath).getName();
        return searchFile(repoDir, fileName);
    }

    /**
     * 递归搜索文件
     */
    private File searchFile(File dir, String fileName) {
        if (!dir.isDirectory() || dir.getName().equals(".git") || dir.getName().equals("target")) {
            return null;
        }
        File[] files = dir.listFiles();
        if (files == null) return null;
        for (File f : files) {
            if (f.isFile() && f.getName().equals(fileName)) return f;
            if (f.isDirectory()) {
                File found = searchFile(f, fileName);
                if (found != null) return found;
            }
        }
        return null;
    }

    /**
     * 从堆栈中搜索代码
     */
    private List<CodeContext> searchByStack(File repoDir, TraceContext traceContext) {
        List<CodeContext> contexts = new ArrayList<>();
        String stack = traceContext.getErrorStack();
        if (stack == null || stack.isEmpty()) return contexts;

        // 提取堆栈中的类名
        Matcher matcher = FQCN_PATTERN.matcher(stack);
        int found = 0;
        while (matcher.find() && found < 3) {
            String fqcn = matcher.group(1);
            // 跳过 JDK 类
            if (fqcn.startsWith("java.") || fqcn.startsWith("javax.") || fqcn.startsWith("sun.")
                    || fqcn.startsWith("jdk.") || fqcn.startsWith("org.springframework.")) {
                continue;
            }
            String path = classNameToPath(fqcn);
            File sourceFile = findSourceFile(repoDir, path);
            if (sourceFile != null && sourceFile.exists()) {
                try {
                    String content = Files.readString(sourceFile.toPath());
                    String relPath = repoDir.toPath().relativize(sourceFile.toPath()).toString();
                    String className = fqcn.substring(fqcn.lastIndexOf('.') + 1);
                    contexts.add(new CodeContext(relPath, content, "<unknown>", className));
                    found++;
                } catch (IOException e) {
                    log.warn("[CodeAgent] Failed to read {}: {}", sourceFile, e.getMessage());
                }
            }
        }
        return contexts;
    }

    /**
     * 代码上下文
     */
    public static class CodeContext {
        private final String filePath;
        private final String content;
        private final String methodName;
        private final String className;

        public CodeContext(String filePath, String content, String methodName, String className) {
            this.filePath = filePath;
            this.content = content;
            this.methodName = methodName;
            this.className = className;
        }

        public String getFilePath() { return filePath; }
        public String getContent() { return content; }
        public String getMethodName() { return methodName; }
        public String getClassName() { return className; }
    }

    /**
     * 链路上下文
     */
    public static class TraceContext {
        private String traceId;
        private String operationName;
        private String errorMessage;
        private String errorStack;
        private String aiAnalysis;

        public String getTraceId() { return traceId; }
        public void setTraceId(String traceId) { this.traceId = traceId; }
        public String getOperationName() { return operationName; }
        public void setOperationName(String operationName) { this.operationName = operationName; }
        public String getErrorMessage() { return errorMessage; }
        public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
        public String getErrorStack() { return errorStack; }
        public void setErrorStack(String errorStack) { this.errorStack = errorStack; }
        public String getAiAnalysis() { return aiAnalysis; }
        public void setAiAnalysis(String aiAnalysis) { this.aiAnalysis = aiAnalysis; }
    }
}
