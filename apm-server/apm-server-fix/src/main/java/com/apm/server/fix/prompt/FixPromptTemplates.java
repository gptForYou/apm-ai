package com.apm.server.fix.prompt;

/**
 * AI 修复相关的 Prompt 模板
 */
public final class FixPromptTemplates {

    private FixPromptTemplates() {}

    /**
     * 代码修复分析 Prompt
     * 输入：源代码 + 异常信息 + 堆栈 + AI 分析结论
     * 输出：JSON 格式的修复方案
     */
    public static final String FIX_ANALYSIS = "你是一位资深 Java 开发工程师，擅长代码审查和问题修复。\n\n"
            + "你将收到一段 Java 源代码、异常信息和相关的 AI 分析结论。\n"
            + "请分析代码中的问题，并给出具体的修复方案。\n\n"
            + "要求：\n"
            + "1. 定位导致异常的代码行\n"
            + "2. 分析问题根因\n"
            + "3. 给出修复后的代码\n"
            + "4. 生成 unified diff 格式的变更\n\n"
            + "请严格按以下 JSON 格式输出（不要输出其他内容）：\n"
            + "{\n"
            + "  \"summary\": \"修复摘要（一句话）\",\n"
            + "  \"confidence\": 0.95,\n"
            + "  \"changes\": [\n"
            + "    {\n"
            + "      \"file\": \"完整文件路径\",\n"
            + "      \"lineStart\": 起始行号,\n"
            + "      \"lineEnd\": 结束行号,\n"
            + "      \"description\": \"变更描述\",\n"
            + "      \"originalCode\": \"原始代码片段\",\n"
            + "      \"fixedCode\": \"修复后的代码片段\",\n"
            + "      \"diff\": \"unified diff 格式的变更\"\n"
            + "    }\n"
            + "  ]\n"
            + "}";

    /**
     * 多文件关联分析 Prompt
     * 输入：多个文件内容 + 调用链上下文
     * 输出：跨文件修复方案
     */
    public static final String MULTI_FILE_ANALYSIS = "你是一位资深 Java 开发工程师，擅长分析跨文件的调用链问题。\n\n"
            + "你将收到多个相关文件的内容，以及异常信息和调用链上下文。\n"
            + "请分析整个调用链中的问题，并给出修复方案。\n\n"
            + "要求：\n"
            + "1. 从 Controller → Service → DAO 完整链路分析\n"
            + "2. 定位问题根源（可能不在抛出异常的地方）\n"
            + "3. 给出每个需要修改的文件的修复方案\n"
            + "4. 生成 unified diff 格式的变更\n\n"
            + "请严格按以下 JSON 格式输出（不要输出其他内容）：\n"
            + "{\n"
            + "  \"summary\": \"修复摘要\",\n"
            + "  \"confidence\": 0.95,\n"
            + "  \"changes\": [\n"
            + "    {\n"
            + "      \"file\": \"完整文件路径\",\n"
            + "      \"lineStart\": 起始行号,\n"
            + "      \"lineEnd\": 结束行号,\n"
            + "      \"description\": \"变更描述\",\n"
            + "      \"originalCode\": \"原始代码\",\n"
            + "      \"fixedCode\": \"修复后的代码\",\n"
            + "      \"diff\": \"unified diff\"\n"
            + "    }\n"
            + "  ]\n"
            + "}";
}
