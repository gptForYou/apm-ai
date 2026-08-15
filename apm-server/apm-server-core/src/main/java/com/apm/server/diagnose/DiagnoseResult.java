package com.apm.server.diagnose;

import lombok.Builder;
import lombok.Data;

/**
 * 一次诊断记录
 */
@Data
@Builder
public class DiagnoseResult {

    /** 诊断记录 ID */
    private String id;

    /** 触发原因：MANUAL / SLOW / ERROR */
    private String reason;

    /** 目标服务 */
    private String serviceName;

    /** 目标服务实例（同 traceId 上报的实例，可为空） */
    private String instanceId;

    /** 关联的 traceId（可为空） */
    private String traceId;

    /** 目标类（可为空） */
    private String targetClass;

    /** 目标方法（可为空） */
    private String targetMethod;

    /** 执行的 Arthas 命令 */
    private String command;

    /** 结果状态：SUCCEEDED / FAILED / REFUSED / TIMEOUT / ERROR */
    private String state;

    /** 可读摘要（trace/watch/line/stack 解析） */
    private String summary;

    /** 命令耗时（毫秒） */
    private long durationMs;

    /** 本次命令实际发送的 Arthas Http API 地址 */
    private String targetBaseUrl;

    /** 原始响应 JSON */
    private String rawJson;

    /** 创建时间戳（毫秒） */
    private long createdAt;
}
