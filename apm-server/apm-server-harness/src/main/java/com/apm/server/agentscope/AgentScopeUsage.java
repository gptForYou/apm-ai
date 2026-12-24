package com.apm.server.agentscope;

import io.agentscope.core.model.ChatUsage;

/**
 * 与 AgentScope {@link ChatUsage} 解耦的 Token 累计器，供 AI 分析与后续修复侧复用。
 *
 * <p>字段与现有 TokenUsage DTO 保持一致：prompt/completion/total/cached/calls。</p>
 */
public class AgentScopeUsage {

    private long promptTokens;
    private long completionTokens;
    private long totalTokens;
    private long cachedTokens;
    private int calls;

    public void add(ChatUsage usage) {
        if (usage == null) {
            return;
        }
        promptTokens += usage.getInputTokens();
        completionTokens += usage.getOutputTokens();
        totalTokens += usage.getTotalTokens();
        cachedTokens += usage.getCachedTokens();
        calls++;
    }

    public long getPromptTokens() {
        return promptTokens;
    }

    public long getCompletionTokens() {
        return completionTokens;
    }

    public long getTotalTokens() {
        return totalTokens;
    }

    public long getCachedTokens() {
        return cachedTokens;
    }

    public int getCalls() {
        return calls;
    }

    public boolean isEmpty() {
        return promptTokens == 0 && completionTokens == 0 && totalTokens == 0
                && cachedTokens == 0 && calls == 0;
    }
}
