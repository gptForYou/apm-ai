package com.apm.server.ai;

import com.apm.common.model.LogDTO;
import com.apm.server.ai.dto.AiAnalysisRequest;
import com.apm.server.ai.dto.AiAnalysisResponse;

import java.util.List;

/**
 * 只读分析阶段接口。Legacy 与 AgentScope 引擎返回相同的响应结构。
 */
public interface AnalysisEngine {

    AiAnalysisResponse analyze(AiAnalysisRequest request,
                               List<LogDTO> errorLogs,
                               List<AiAnalysisResponse.ErrorCluster> clusters,
                               String logsBlock,
                               long startTime,
                               long endTime);
}
