package com.apm.server.diagnose;

import lombok.Data;

/**
 * 手动诊断请求体
 * <p>
 * 两种用法：
 * 1) 直接下发命令：传 command（可选 serviceName / traceId / targetClass / targetMethod 仅作记录）
 * 2) 按 traceId 自动定位最慢/异常方法：传 traceId + reason=SLOW|ERROR
 */
@Data
public class DiagnoseRequest {

    /** 直接执行的 Arthas 命令（优先） */
    private String command;

    /** 目标服务（仅记录） */
    private String serviceName;

    /** 目标服务实例（仅记录，优先用于路由 Arthas 地址） */
    private String instanceId;

    /** 关联 traceId */
    private String traceId;

    /** 触发原因：MANUAL / SLOW / ERROR */
    private String reason;

    /** 目标类（仅记录，配合 command 使用） */
    private String targetClass;

    /** 目标方法（仅记录，配合 command 使用） */
    private String targetMethod;
}
