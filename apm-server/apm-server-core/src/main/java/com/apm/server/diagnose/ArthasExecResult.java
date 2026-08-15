package com.apm.server.diagnose;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Arthas Http API 一次 exec 的响应结果（结构化）
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ArthasExecResult {

    /** 请求处理状态：SUCCEEDED / FAILED / REFUSED / SCHEDULED */
    private String state;

    /** 任务状态：TERMINATED 表示正常结束 */
    private String jobStatus;

    /** 是否超时 */
    private boolean timeExpired;

    /** 命令退出码：0 成功，非 0 失败 */
    private int statusCode;

    /** 命令原始输出 */
    private List<Map<String, Object>> results = new ArrayList<>();

    /** 完整原始响应 JSON */
    private String rawJson;

    public boolean isOk() {
        return "SUCCEEDED".equalsIgnoreCase(state)
                && statusCode == 0
                && !timeExpired;
    }
}
