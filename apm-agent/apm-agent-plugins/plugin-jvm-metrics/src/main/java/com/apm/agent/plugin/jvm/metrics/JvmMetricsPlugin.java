package com.apm.agent.plugin.jvm.metrics;

import com.apm.agent.config.AgentConfig;
import com.apm.agent.plugin.ApmPlugin;
import com.apm.agent.reporter.GRPCReporter;
import com.apm.protocol.metric.MetricReport;
import net.bytebuddy.agent.builder.AgentBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * JVM 指标采集插件 —— 无需字节码增强，定时通过 JMX 采集本进程运行时指标并上报。
 * <p>
 * 默认每 10s 采集一次，可通过 JVM 参数 {@code -Dapm.jvm.metric.interval_ms=5000} 调整。
 */
public class JvmMetricsPlugin implements ApmPlugin {

    private static final Logger logger = LoggerFactory.getLogger(JvmMetricsPlugin.class);

    @Override
    public String name() {
        return "jvm-metrics";
    }

    @Override
    public AgentBuilder defineTransform(AgentBuilder agentBuilder, AgentConfig config, GRPCReporter reporter) {
        long intervalMs = 10_000L;
        String configured = System.getProperty("apm.jvm.metric.interval_ms");
        if (configured != null && !configured.isEmpty()) {
            try {
                intervalMs = Long.parseLong(configured);
            } catch (NumberFormatException e) {
                logger.warn("[APM-Agent][JvmMetrics] Invalid apm.jvm.metric.interval_ms: {}", configured);
            }
        }
        long finalIntervalMs = intervalMs;

        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "apm-jvm-metrics");
            t.setDaemon(true);
            return t;
        });

        scheduler.scheduleWithFixedDelay(() -> {
            try {
                MetricReport report = JvmMetricCollector.collect(config.getServiceName(), instanceId(config));
                reporter.reportMetric(report);
                logger.debug("[APM-Agent][JvmMetrics] Reported {} metrics", report.getMetricsCount());
            } catch (Throwable t) {
                logger.warn("[APM-Agent][JvmMetrics] Collect/report failed: {}", t.getMessage());
            }
        }, 5_000L, finalIntervalMs, TimeUnit.MILLISECONDS);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            scheduler.shutdownNow();
            try {
                MetricReport report = JvmMetricCollector.collect(config.getServiceName(), instanceId(config));
                reporter.reportMetric(report);
            } catch (Throwable ignored) {
            }
        }, "apm-jvm-metrics-shutdown"));

        logger.info("[APM-Agent][JvmMetrics] Started, interval={}ms", finalIntervalMs);
        return agentBuilder;
    }

    private String instanceId(AgentConfig config) {
        try {
            return config.getServiceName() + "@" + java.net.InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return config.getServiceName() + "@unknown";
        }
    }
}