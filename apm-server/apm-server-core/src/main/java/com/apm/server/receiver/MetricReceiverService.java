package com.apm.server.receiver;

import com.apm.common.model.JvmMetricDTO;
import com.apm.protocol.metric.Metric;
import com.apm.protocol.metric.MetricReport;
import com.apm.protocol.metric.MetricReportResponse;
import com.apm.protocol.metric.MetricReportServiceGrpc;
import com.apm.protocol.metric.MetricTag;
import com.apm.server.storage.spi.JvmMetricStorage;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * gRPC JVM 指标接收服务 —— Agent 上报 JVM 指标数据入口
 */
public class MetricReceiverService extends MetricReportServiceGrpc.MetricReportServiceImplBase {

    private static final Logger logger = LoggerFactory.getLogger(MetricReceiverService.class);

    private final JvmMetricStorage metricStorage;

    public MetricReceiverService(JvmMetricStorage metricStorage) {
        this.metricStorage = metricStorage;
    }

    @Override
    public void report(MetricReport request, StreamObserver<MetricReportResponse> responseObserver) {
        try {
            List<JvmMetricDTO> metrics = new ArrayList<>();
            for (Metric metric : request.getMetricsList()) {
                JvmMetricDTO dto = new JvmMetricDTO();
                dto.setServiceName(request.getServiceName());
                dto.setServiceInstance(request.getServiceInstance());
                dto.setTimestamp(request.getTimestamp());
                dto.setName(metric.getName());
                dto.setValue(metric.getValue());
                Map<String, String> tags = new HashMap<>();
                for (MetricTag tag : metric.getTagsList()) {
                    tags.put(tag.getKey(), tag.getValue());
                }
                dto.setTags(tags);
                metrics.add(dto);
            }

            metricStorage.saveMetrics(metrics);
            logger.info("[Receiver] Saved {} jvm metrics from {}", metrics.size(), request.getServiceInstance());

            responseObserver.onNext(MetricReportResponse.newBuilder().setSuccess(true).build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            logger.error("[Receiver] Error saving jvm metrics", e);
            responseObserver.onNext(MetricReportResponse.newBuilder()
                    .setSuccess(false)
                    .setMessage(e.getMessage())
                    .build());
            responseObserver.onCompleted();
        }
    }
}