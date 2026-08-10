package com.apm.server.analyzer;

import com.apm.common.model.SpanDTO;
import com.apm.protocol.trace.KeyValue;
import com.apm.protocol.trace.SpanObject;
import com.apm.server.storage.spi.TraceStorage;
import com.lmax.disruptor.EventHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Disruptor 消费者 —— 聚合 Span 并批量写入存储
 */
public class SpanEventHandler implements EventHandler<SpanEvent> {

    private static final Logger logger = LoggerFactory.getLogger(SpanEventHandler.class);
    private static final int FLUSH_BATCH_SIZE = 100;
    private static final long FLUSH_INTERVAL_MS = 2000;

    private final TraceStorage storage;
    private final List<PendingSpan> buffer = new ArrayList<>();
    private final ScheduledExecutorService flusher;

    public SpanEventHandler(TraceStorage storage) {
        this.storage = storage;
        this.flusher = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "apm-flusher");
            t.setDaemon(true);
            return t;
        });
        this.flusher.scheduleWithFixedDelay(this::flush, FLUSH_INTERVAL_MS, FLUSH_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    @Override
    public void onEvent(SpanEvent event, long sequence, boolean endOfBatch) {
        buffer.add(new PendingSpan(event.getServiceName(), event.getServiceInstance(), convert(event.getSpanObject())));
        event.clear();

        if (buffer.size() >= FLUSH_BATCH_SIZE || endOfBatch) {
            flush();
        }
    }

    private synchronized void flush() {
        if (buffer.isEmpty()) return;

        // 按 service 分组写入
        Map<String, List<PendingSpan>> grouped = new HashMap<>();
        for (PendingSpan ps : buffer) {
            grouped.computeIfAbsent(ps.serviceName + "|" + ps.serviceInstance, k -> new ArrayList<>()).add(ps);
        }

        for (Map.Entry<String, List<PendingSpan>> entry : grouped.entrySet()) {
            List<PendingSpan> spans = entry.getValue();
            String serviceName = spans.get(0).serviceName;
            String serviceInstance = spans.get(0).serviceInstance;
            List<SpanDTO> dtos = new ArrayList<>();
            for (PendingSpan ps : spans) {
                dtos.add(ps.spanDTO);
            }
            try {
                storage.saveSpans(serviceName, serviceInstance, dtos);
                logger.info("[Analyzer] Stored {} spans for service={}", dtos.size(), serviceName);
            } catch (Exception e) {
                logger.error("[Analyzer] Flush to storage failed: {}", e.getMessage());
            }
        }

        buffer.clear();
    }

    private SpanDTO convert(SpanObject obj) {
        Map<String, String> tags = new HashMap<>();
        for (KeyValue kv : obj.getTagsList()) {
            tags.put(kv.getKey(), kv.getValue());
        }

        String errorKind = tags.get("error.kind");
        String errorClass = tags.get("error.class");
        String errorMessage = tags.get("error.message");
        String errorStack = tags.get("error.stack");

        // 异常信息已落专门字段，从 tags 中剔除，避免堆栈的新行/引号破坏朴素 JSON 存取
        tags.remove("error.kind");
        tags.remove("error.class");
        tags.remove("error.message");
        tags.remove("error.stack");

        return SpanDTO.builder()
                .spanId(obj.getSpanId())
                .parentSpanId(obj.getParentSpanId())
                .traceId(obj.getTraceId())
                .operationName(obj.getOperationName())
                .spanType(obj.getSpanType().name())
                .spanLayer(obj.getSpanLayer().name())
                .startTime(obj.getStartTime())
                .endTime(obj.getEndTime())
                .error(obj.getIsError())
                .errorKind(errorKind)
                .errorClass(errorClass)
                .errorMessage(errorMessage)
                .errorStack(errorStack)
                .peer(obj.getPeer())
                .tags(tags)
                .build();
    }

    private static class PendingSpan {
        final String serviceName;
        final String serviceInstance;
        final SpanDTO spanDTO;

        PendingSpan(String serviceName, String serviceInstance, SpanDTO spanDTO) {
            this.serviceName = serviceName;
            this.serviceInstance = serviceInstance;
            this.spanDTO = spanDTO;
        }
    }
}
