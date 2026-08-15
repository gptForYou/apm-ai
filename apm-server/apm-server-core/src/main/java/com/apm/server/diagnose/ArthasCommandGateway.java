package com.apm.server.diagnose;

/**
 * Arthas 命令执行网关 —— 统一"向目标 Agent 下发诊断命令"的抽象。
 * <p>
 * 当前实现基于 Arthas Http API（POST {baseUrl}/api）；生产环境可扩展为
 * 走 Arthas Tunnel Server（WebSocket）或本地 agent 注册表寻址。
 */
public interface ArthasCommandGateway {

    /**
     * 同步执行一条 Arthas 命令
     *
     * @param command     Arthas 命令行
     * @param timeoutMs   执行超时（毫秒）
     * @return 结构化执行结果
     * @throws Exception 网络/协议异常
     */
    ArthasExecResult exec(String command, long timeoutMs) throws Exception;

    /**
     * 同步执行一条 Arthas 命令（指定目标 Arthas Http API，支持多服务路由）
     *
     * @param command   Arthas 命令行
     * @param timeoutMs 执行超时（毫秒）
     * @param baseUrl   目标 Arthas Http API 地址，如 http://127.0.0.1:8563
     * @return 结构化执行结果
     * @throws Exception 网络/协议异常
     */
    ArthasExecResult exec(String command, long timeoutMs, String baseUrl) throws Exception;
}
