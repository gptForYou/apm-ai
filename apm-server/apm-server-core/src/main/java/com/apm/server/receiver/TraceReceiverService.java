package com.apm.server.receiver;

import com.apm.protocol.trace.*;
import com.apm.server.analyzer.SpanEvent;
import com.apm.server.analyzer.SpanEventProducer;
import com.apm.server.diagnose.ArthasInstanceRegistry;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * gRPC Trace 接收服务 —— Agent 上报数据入口
 */
public class TraceReceiverService extends TraceReportServiceGrpc.TraceReportServiceImplBase {

    private static final Logger logger = LoggerFactory.getLogger(TraceReceiverService.class);

    private final SpanEventProducer producer;
    private final ArthasInstanceRegistry instanceRegistry;

    public TraceReceiverService(SpanEventProducer producer, ArthasInstanceRegistry instanceRegistry) {
        this.producer = producer;
        this.instanceRegistry = instanceRegistry;
    }

    @Override
    public void report(TraceSegmentReport request, StreamObserver<ReportResponse> responseObserver) {
        try {
            String serviceName = request.getServiceName();
            String serviceInstance = request.getServiceInstance();
            int spanCount = request.getSpansList().size();
            logger.info("[Receiver] Received report: service={}, spans={}", serviceName, spanCount);

            // 维护实例注册表：Agent 上报的 host / arthasUrl 随 Trace 元数据自动注册
            instanceRegistry.register(serviceName, serviceInstance, request.getHost(), request.getArthasUrl());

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

    @Override
    public void register(AgentRegister request, StreamObserver<ReportResponse> responseObserver) {
        try {
            String serviceName = request.getServiceName();
            String serviceInstance = request.getServiceInstance();
            instanceRegistry.register(serviceName, serviceInstance, request.getHost(), request.getArthasUrl());
            logger.info("[Receiver] Instance registered: service={}, instance={}, host={}, arthasUrl={}",
                    serviceName, serviceInstance, request.getHost(), request.getArthasUrl());
            responseObserver.onNext(ReportResponse.newBuilder().setSuccess(true).build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            logger.error("[Receiver] Error processing register", e);
            responseObserver.onNext(ReportResponse.newBuilder()
                    .setSuccess(false)
                    .setMessage(e.getMessage())
                    .build());
            responseObserver.onCompleted();
        }
    }
}
