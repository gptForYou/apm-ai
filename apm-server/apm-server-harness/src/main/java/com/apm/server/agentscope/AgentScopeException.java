package com.apm.server.agentscope;

/**
 * AgentScope/Harness 受控异常。
 *
 * <p>用于初始化失败、配置不可用、模型/事件解析失败等场景。调用方（例如
 * RoutingAnalysisEngine）捕获后回退 Legacy 路径，不把异常内容直接暴露给前端。</p>
 */
public class AgentScopeException extends RuntimeException {

    public AgentScopeException(String message) {
        super(message);
    }

    public AgentScopeException(String message, Throwable cause) {
        super(message, cause);
    }
}
