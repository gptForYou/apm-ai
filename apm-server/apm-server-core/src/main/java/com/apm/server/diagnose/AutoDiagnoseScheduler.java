package com.apm.server.diagnose;

import com.apm.common.model.TraceDTO;
import com.apm.server.storage.spi.TraceStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 自动诊断调度器 —— 周期扫描最近时间窗内的慢/异常 Trace，触发 Arthas 诊断。
 * <p>
 * 规则：
 * - 慢 Trace：duration &gt;= apm.diagnose.slow-threshold-ms
 * - 异常 Trace：包含 error span
 * - 同一 traceId 只诊断一次；命中 auto-rate-limit-per-minute 限流
 */
@Component
public class AutoDiagnoseScheduler {

    private static final Logger logger = LoggerFactory.getLogger(AutoDiagnoseScheduler.class);

    private final ArthasDiagnoseProperties properties;
    private final ArthasDiagnoseService diagnoseService;
    private final TraceStorage traceStorage;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "apm-auto-diagnose-scan");
        t.setDaemon(true);
        return t;
    });

    /** 诊断命令执行线程池（与扫描线程分离，避免慢命令阻塞扫描） */
    private final java.util.concurrent.ExecutorService diagnoser = java.util.concurrent.Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "apm-auto-diagnose-exec");
        t.setDaemon(true);
        return t;
    });

    /** 已诊断的 traceId 集合（去重） */
    private final Set<String> processedTraceIds = ConcurrentHashMap.newKeySet();

    public AutoDiagnoseScheduler(ArthasDiagnoseProperties properties,
                                 ArthasDiagnoseService diagnoseService,
                                 TraceStorage traceStorage) {
        this.properties = properties;
        this.diagnoseService = diagnoseService;
        this.traceStorage = traceStorage;
    }

    @PostConstruct
    public void start() {
        scheduler.scheduleWithFixedDelay(this::scan, 5, 10, TimeUnit.SECONDS);
        logger.info("[Diagnose] 自动诊断调度器已启动: slow>={}ms, error={}, rate={}/min",
                properties.getSlowThresholdMs(),
                properties.isErrorAutoDiagnose(),
                properties.getAutoRateLimitPerMinute());
    }

    @PreDestroy
    public void stop() {
        scheduler.shutdownNow();
        diagnoser.shutdownNow();
    }

    void scan() {
        try {
            if (!properties.isEnabled() || !properties.isAutoEnabled()) {
                return;
            }
            long now = System.currentTimeMillis();
            long start = now - properties.getPollWindowMs();

            if (properties.isErrorAutoDiagnose()) {
                List<TraceDTO> errors = traceStorage.queryAllTraces(
                        start, now, 10, 0, null, null, true, 0, 0, "startTime", "desc");
                for (TraceDTO trace : errors) {
                    if (trace == null || trace.getTraceId() == null) continue;
                    if (!processedTraceIds.add(trace.getTraceId())) continue;
                    triggerAsync(trace.getTraceId(), ArthasDiagnoseService.REASON_ERROR);
                }
            }

            List<TraceDTO> slows = traceStorage.queryAllTraces(
                    start, now, 10, 0, null, null, null,
                    properties.getSlowThresholdMs(), 0, "duration", "desc");
            for (TraceDTO trace : slows) {
                if (trace == null || trace.getTraceId() == null) continue;
                if (!processedTraceIds.add(trace.getTraceId())) continue;
                triggerAsync(trace.getTraceId(), ArthasDiagnoseService.REASON_SLOW);
            }

            if (processedTraceIds.size() > 5000) {
                processedTraceIds.clear();
            }
        } catch (Exception e) {
            logger.warn("[Diagnose] 自动扫描异常: {}", e.getMessage());
        }
    }

    private void triggerAsync(String traceId, String reason) {
        diagnoser.execute(() -> {
            try {
                DiagnoseResult result = diagnoseService.runForTrace(traceId, reason);
                logger.info("[Diagnose] 自动触发 {} 完成 traceId={} state={} cmd={}",
                        reason, traceId, result.getState(), result.getCommand());
            } catch (Exception e) {
                logger.warn("[Diagnose] 自动诊断执行失败 traceId={}: {}", traceId, e.getMessage());
            }
        });
    }
}
