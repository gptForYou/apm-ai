package com.apm.agent.reporter;

import com.apm.agent.config.AgentConfig;
import com.apm.common.constants.ApmConstants;
import com.apm.common.context.Span;
import com.apm.common.context.SpanReporter;
import com.apm.protocol.log.LogEntry;
import com.apm.protocol.log.LogLevel;
import com.apm.protocol.log.LogReport;
import com.apm.protocol.log.LogReportServiceGrpc;
import com.apm.protocol.metric.MetricReport;
import com.apm.protocol.metric.MetricReportServiceGrpc;
import com.apm.protocol.trace.*;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.stream.Collectors;

/**
 * GRPCReporter —— 异步批量上报 Span 到 Server
 * <p>
 * 队列满时自动丢弃（不阻塞业务线程）。
 */
public class GRPCReporter implements SpanReporter {

    private static final Logger logger = LoggerFactory.getLogger(GRPCReporter.class);

    /** 实例注册心跳间隔（毫秒）：启动即注册，周期性刷新，server 未就绪/重启时自动恢复 */
    private static final long AGENT_REGISTER_INTERVAL_MS = 30000L;

    private final AgentConfig config;
    private final BlockingQueue<Span> queue;
    private final BlockingQueue<LogEntry> logQueue;
    private final ScheduledExecutorService scheduler;
    private ManagedChannel channel;
    private TraceReportServiceGrpc.TraceReportServiceBlockingStub stub;
    private LogReportServiceGrpc.LogReportServiceBlockingStub logStub;
    private MetricReportServiceGrpc.MetricReportServiceBlockingStub metricStub;

    /** 该实例自attach的 Arthas Http API 地址（可为空） */
    private java.util.function.Supplier<String> arthasUrlSupplier;

    public GRPCReporter(AgentConfig config) {
        this.config = config;
        // 有界队列，满时丢弃
        this.queue = new LinkedBlockingQueue<>(10000);
        this.logQueue = new LinkedBlockingQueue<>(20000);
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "apm-reporter");
            t.setDaemon(true);
            return t;
        });
    }

    public void start() {
        String[] parts = config.getBackendUrl().split(":");
        String host = parts[0];
        int port = parts.length > 1 ? Integer.parseInt(parts[1]) : ApmConstants.DEFAULT_GRPC_PORT;

        this.channel = ManagedChannelBuilder.forAddress(host, port)
                .usePlaintext()
                .build();
        this.stub = TraceReportServiceGrpc.newBlockingStub(channel);
        this.logStub = LogReportServiceGrpc.newBlockingStub(channel);
        this.metricStub = MetricReportServiceGrpc.newBlockingStub(channel);

        // 定时批量发送
        scheduler.scheduleWithFixedDelay(this::flush, config.getReportIntervalMs(),
                config.getReportIntervalMs(), TimeUnit.MILLISECONDS);

        // 启动即上报实例信息（服务名/实例ID/主机IP/Arthas 地址），周期心跳刷新，
        // 使 Server 无需配置 targets 即可路由诊断命令
        scheduler.scheduleWithFixedDelay(this::registerAgent, 1,
                AGENT_REGISTER_INTERVAL_MS, TimeUnit.MILLISECONDS);

        logger.info("[APM-Agent] Reporter started, target={}:{}", host, port);
    }

    /**
     * 上报本实例注册信息（非阻塞式 gRPC 调用，失败下周期自动重试）
     */
    private void registerAgent() {
        if (stub == null) return;
        try {
            AgentRegister.Builder builder = AgentRegister.newBuilder()
                    .setServiceName(config.getServiceName())
                    .setServiceInstance(getInstanceId())
                    .setHost(getHostAddress());
            if (arthasUrlSupplier != null) {
                String url = arthasUrlSupplier.get();
                if (url != null && !url.isEmpty()) {
                    builder.setArthasUrl(url);
                }
            }
            stub.register(builder.build());
            logger.debug("[APM-Agent] Instance registered: {}@{} host={}", config.getServiceName(),
                    getInstanceId(), getHostAddress());
        } catch (Exception e) {
            logger.debug("[APM-Agent] Instance register failed (will retry): {}", e.getMessage());
        }
    }

    /**
     * 上报一个已完成的 Span（非阻塞，队列满则丢弃）
     */
    public void report(Span span) {
        if (span == null) return;
        boolean offered = queue.offer(span);
        if (!offered) {
            logger.debug("[APM-Agent] Queue full, span dropped: {}", span.getOperationName());
        }
    }

    /**
     * 上报一条日志（非阻塞，队列满则丢弃）
     */
    public void reportLog(LogEntry entry) {
        if (entry == null) return;
        boolean offered = logQueue.offer(entry);
        if (!offered) {
            logger.debug("[APM-Agent] Log queue full, log dropped");
        }
    }

    /**
     * 上报一批 JVM 指标（同步发送，指标低频所以直接 gRPC 调用）
     */
    public void reportMetric(MetricReport report) {
        if (report == null || metricStub == null) return;
        try {
            metricStub.report(report);
        } catch (Exception e) {
            logger.warn("[APM-Agent] Metric report failed: {}", e.getMessage());
        }
    }

    public void setArthasUrlSupplier(java.util.function.Supplier<String> arthasUrlSupplier) {
        this.arthasUrlSupplier = arthasUrlSupplier;
    }

    public void shutdown() {
        flush(); // 最后一次 flush
        scheduler.shutdown();
        if (channel != null && !channel.isShutdown()) {
            channel.shutdown();
        }
        logger.info("[APM-Agent] Reporter stopped.");
    }

    private void flush() {
        flushSpans();
        flushLogs();
    }

    private void flushLogs() {
        List<LogEntry> batch = new ArrayList<>(config.getReportBatchSize());
        logQueue.drainTo(batch, config.getReportBatchSize());
        if (batch.isEmpty() || logStub == null) return;

        try {
            LogReport.Builder reportBuilder = LogReport.newBuilder();
            for (LogEntry entry : batch) {
                reportBuilder.addEntries(entry);
            }
            logStub.report(reportBuilder.build());
            logger.debug("[APM-Agent] Reported {} logs", batch.size());
        } catch (Exception e) {
            logger.warn("[APM-Agent] Log report failed, {} logs lost: {}", batch.size(), e.getMessage());
        }
    }

    private void flushSpans() {
        List<Span> batch = new ArrayList<>(config.getReportBatchSize());
        queue.drainTo(batch, config.getReportBatchSize());
        if (batch.isEmpty()) return;

        try {
            // 按 traceId 分组上报，确保同一链路的所有 span 在同一个 TraceSegment 中
            Map<String, List<Span>> grouped = batch.stream()
                    .collect(Collectors.groupingBy(Span::getTraceId));

            for (Map.Entry<String, List<Span>> entry : grouped.entrySet()) {
                String traceId = entry.getKey();
                List<Span> spans = entry.getValue();

                TraceSegmentReport.Builder reportBuilder = TraceSegmentReport.newBuilder()
                        .setServiceName(config.getServiceName())
                        .setServiceInstance(getInstanceId())
                        .setTraceId(traceId)
                        .setHost(getHostAddress());
                if (arthasUrlSupplier != null) {
                    String url = arthasUrlSupplier.get();
                    if (url != null && !url.isEmpty()) {
                        reportBuilder.setArthasUrl(url);
                    }
                }

                for (Span span : spans) {
                    reportBuilder.addSpans(convertSpan(span));
                }

                stub.report(reportBuilder.build());
            }

            logger.debug("[APM-Agent] Reported {} spans in {} trace groups", batch.size(), grouped.size());
        } catch (Exception e) {
            logger.warn("[APM-Agent] Report failed, {} spans lost: {}", batch.size(), e.getMessage());
        }
    }

    private SpanObject convertSpan(Span span) {
        SpanObject.Builder builder = SpanObject.newBuilder()
                .setSpanId(span.getSpanId())
                .setParentSpanId(span.getParentSpanId() != null ? span.getParentSpanId() : "")
                .setTraceId(span.getTraceId())
                .setOperationName(span.getOperationName())
                .setSpanType(mapSpanType(span.getSpanType()))
                .setSpanLayer(mapSpanLayer(span.getSpanLayer()))
                .setStartTime(span.getStartTime())
                .setEndTime(span.getEndTime())
                .setIsError(span.isError());

        if (span.getPeer() != null) {
            builder.setPeer(span.getPeer());
        }

        for (Map.Entry<String, String> entry : span.getTags().entrySet()) {
            builder.addTags(KeyValue.newBuilder().setKey(entry.getKey()).setValue(entry.getValue()));
        }

        for (Span.LogEvent log : span.getLogs()) {
            LogEvent.Builder logBuilder = LogEvent.newBuilder().setTime(log.getTime());
            for (Map.Entry<String, String> entry : log.getData().entrySet()) {
                logBuilder.addData(KeyValue.newBuilder().setKey(entry.getKey()).setValue(entry.getValue()));
            }
            builder.addLogs(logBuilder);
        }

        return builder.build();
    }

    private SpanType mapSpanType(String type) {
        if (type == null) return SpanType.LOCAL;
        switch (type) {
            case "ENTRY": return SpanType.ENTRY;
            case "EXIT": return SpanType.EXIT;
            default: return SpanType.LOCAL;
        }
    }

    private SpanLayer mapSpanLayer(String layer) {
        if (layer == null) return SpanLayer.HTTP;
        switch (layer) {
            case "DATABASE": return SpanLayer.DATABASE;
            case "RPC": return SpanLayer.RPC;
            case "MQ": return SpanLayer.MQ;
            case "CACHE": return SpanLayer.CACHE;
            default: return SpanLayer.HTTP;
        }
    }

    private String getHostAddress() {
        try {
            return java.net.InetAddress.getLocalHost().getHostAddress();
        } catch (Exception e) {
            return "";
        }
    }

    private String getInstanceId() {
        return config.getServiceName() + "@" + getHostName();
    }

    private String getHostName() {
        try {
            return java.net.InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "unknown";
        }
    }
}
