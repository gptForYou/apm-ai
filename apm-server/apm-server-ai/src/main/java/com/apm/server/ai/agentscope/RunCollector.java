package com.apm.server.ai.agentscope;

import com.apm.server.ai.dto.AiAnalysisResponse;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 单次分析请求的只读工具调用记录器；不写全局静态状态，不跨请求复用。
 */
public class RunCollector {

    private final int maxTotalCalls;
    private final List<AiAnalysisResponse.AnalysisStep> steps = new ArrayList<>();
    private int stepSeq;
    private int callCount;

    public RunCollector(int maxTotalCalls) {
        this.maxTotalCalls = Math.max(1, maxTotalCalls);
    }

    /** 预留一次工具调用；超过 maxSteps * maxToolCallsPerStep 时返回 false。 */
    public synchronized boolean reserveCall() {
        if (callCount >= maxTotalCalls) {
            return false;
        }
        callCount++;
        return true;
    }

    public synchronized void record(String tool, Map<String, Object> arguments,
                                    boolean success, String summary, String observation) {
        AiAnalysisResponse.AnalysisStep step = new AiAnalysisResponse.AnalysisStep();
        step.setStep(++stepSeq);
        step.setTool(tool);
        step.setArguments(sanitizeArgs(arguments));
        step.setSuccess(success);
        step.setSummary(truncate(summary, 500));
        step.setObservation(truncate(observation, 1000));
        steps.add(step);
    }

    public synchronized List<AiAnalysisResponse.AnalysisStep> snapshotSteps() {
        return new ArrayList<>(steps);
    }

    public synchronized int getToolCallCount() {
        return callCount;
    }

    private static Map<String, Object> sanitizeArgs(Map<String, Object> args) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (args == null || args.isEmpty()) {
            return result;
        }
        int count = 0;
        for (Map.Entry<String, Object> entry : args.entrySet()) {
            if (count++ >= 10) {
                break;
            }
            String key = truncate(entry.getKey(), 50);
            Object value = entry.getValue();
            if (value == null || value instanceof Number || value instanceof Boolean) {
                result.put(key, value);
            } else {
                result.put(key, truncate(String.valueOf(value), 300));
            }
        }
        return result;
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength) + "...";
    }
}
