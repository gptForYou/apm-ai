package com.apm.server.config;

import com.apm.server.storage.spi.JvmMetricStorage;
import com.apm.server.storage.spi.LogStorage;
import com.apm.server.storage.spi.TraceStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * TTL 定时清理调度器 —— 定期删除过期的 Trace / Log / Metric 数据。
 * <p>
 * 仅在 {@code apm.ttl.enabled=true} 时激活。
 * 清理策略：删除 cutoffTime（当前时间 - retentionDays）之前的数据。
 * <ul>
 *   <li>Trace：delete-by-query（OpenSearch）或 DELETE FROM（H2/MySQL）</li>
 *   <li>Log：删除 cutoff 之前的按天索引、cutoff 当天按 log_time 删除文档（OpenSearch）或 DELETE FROM（H2/MySQL）</li>
 *   <li>Metric：delete-by-query（OpenSearch）或 DELETE FROM（H2/MySQL）</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(prefix = "apm.ttl", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(TtlProperties.class)
@EnableScheduling
public class TtlScheduler {

    private static final Logger logger = LoggerFactory.getLogger(TtlScheduler.class);

    private final TraceStorage traceStorage;
    private final LogStorage logStorage;
    private final JvmMetricStorage metricStorage;
    private final TtlProperties props;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public TtlScheduler(TraceStorage traceStorage, LogStorage logStorage,
                        JvmMetricStorage metricStorage, TtlProperties props) {
        this.traceStorage = traceStorage;
        this.logStorage = logStorage;
        this.metricStorage = metricStorage;
        this.props = props;
        logger.info("[TTL] Scheduler initialized, retentionDays={}, intervalHours={}",
                props.getRetentionDays(), props.getCleanupIntervalHours());
    }

    /**
     * 启动时立即执行一次清理，之后每 6 小时定时执行。
     * fixedRate = 6 * 3600 * 1000 = 21600000ms
     */
    @Scheduled(initialDelay = 60_000, fixedRate = 21600000)
    public void cleanup() {
        if (!running.compareAndSet(false, true)) {
            logger.debug("[TTL] Previous cleanup still running, skip this round");
            return;
        }
        try {
            long cutoffTime = System.currentTimeMillis() - (long) props.getRetentionDays() * 24 * 3600 * 1000;
            logger.info("[TTL] Starting cleanup, retentionDays={}, cutoffTime={}", props.getRetentionDays(), cutoffTime);

            long t0 = System.currentTimeMillis();
            traceStorage.deleteBefore(cutoffTime);
            long traceCost = System.currentTimeMillis() - t0;

            t0 = System.currentTimeMillis();
            logStorage.deleteBefore(cutoffTime);
            long logCost = System.currentTimeMillis() - t0;

            t0 = System.currentTimeMillis();
            metricStorage.deleteBefore(cutoffTime);
            long metricCost = System.currentTimeMillis() - t0;

            logger.info("[TTL] Cleanup completed, trace={}ms, log={}ms, metric={}ms",
                    traceCost, logCost, metricCost);
        } catch (Exception e) {
            logger.error("[TTL] Cleanup failed: {}", String.valueOf(e.getMessage()), e);
        } finally {
            running.set(false);
        }
    }
}
