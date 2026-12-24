package com.apm.server.analyzer;

import com.apm.protocol.trace.SpanObject;
import com.lmax.disruptor.RingBuffer;
import com.lmax.disruptor.dsl.Disruptor;
import com.lmax.disruptor.util.DaemonThreadFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.annotation.PreDestroy;

/**
 * Disruptor 生产者 —— 将接收到的 Span 推入环形队列
 */
public class SpanEventProducer {

    private static final Logger logger = LoggerFactory.getLogger(SpanEventProducer.class);

    private final RingBuffer<SpanEvent> ringBuffer;
    private final Disruptor<SpanEvent> disruptor;

    public SpanEventProducer(SpanEventHandler handler) {
        int bufferSize = 65536; // 2^16

        this.disruptor = new Disruptor<>(
                SpanEvent::new,
                bufferSize,
                DaemonThreadFactory.INSTANCE
        );

        disruptor.handleEventsWith(handler);
        disruptor.start();
        this.ringBuffer = disruptor.getRingBuffer();

        logger.info("[Analyzer] Disruptor started, bufferSize={}", bufferSize);
    }

    /**
     * 发布一个 Span 事件（非阻塞，队列满时丢弃）
     */
    public void publish(String serviceName, String serviceInstance, SpanObject spanObject) {
        long sequence = ringBuffer.next();
        try {
            SpanEvent event = ringBuffer.get(sequence);
            event.set(serviceName, serviceInstance, spanObject);
        } finally {
            ringBuffer.publish(sequence);
        }
    }

    @PreDestroy
    public void shutdown() {
        disruptor.shutdown();
        logger.info("[Analyzer] Disruptor stopped.");
    }
}
