package com.apm.server.receiver;

import com.apm.protocol.trace.*;
import com.apm.server.analyzer.SpanEvent;
import com.apm.server.analyzer.SpanEventProducer;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * gRPC Trace 接收服务 —— Agent 上报数据入口
 */
public class TraceReceiverService extends TraceReportServiceGrpc.TraceReportServiceImplBase {

    private static final Logger logger = LoggerFactory.getLogger(TraceReceiverService.class);

    private final SpanEventProducer producer;

    public TraceReceiverService(SpanEventProducer producer) {
        this.producer = producer;
    }

    @Override
    public void report(TraceSegmentReport request, StreamObserver<ReportResponse> responseObserver) {
        try {
            String serviceName = request.getServiceName();
            String serviceInstance = request.getServiceInstance();
            int spanCount = request.getSpansList().size();
            logger.info("[Receiver] Received report: service={}, spans={}", serviceName, spanCount);

            // 将 Span 推入 Disruptor 队列（非阻塞）
            for (SpanObject spanObj : request.getSpansList()) {
                producer.publish(serviceName, serviceInstance, spanObj);
            }

            responseObserver.onNext(ReportResponse.newBuilder().setSuccess(true).build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            logger.error("[Receiver] Error processing report", e);
            responseObserver.onNext(ReportResponse.newBuilder()
                    .setSuccess(false)
                    .setMessage(e.getMessage())
                    .build());
            responseObserver.onCompleted();
        }
    }
}
