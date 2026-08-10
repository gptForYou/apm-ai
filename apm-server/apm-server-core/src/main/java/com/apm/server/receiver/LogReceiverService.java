package com.apm.server.receiver;

import com.apm.common.model.LogDTO;
import com.apm.protocol.log.*;
import com.apm.server.storage.spi.LogStorage;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * gRPC 日志接收服务 —— Agent 上报日志数据入口
 */
public class LogReceiverService extends LogReportServiceGrpc.LogReportServiceImplBase {

    private static final Logger logger = LoggerFactory.getLogger(LogReceiverService.class);

    private final LogStorage logStorage;

    public LogReceiverService(LogStorage logStorage) {
        this.logStorage = logStorage;
    }

    @Override
    public void report(LogReport request, StreamObserver<LogReportResponse> responseObserver) {
        try {
            List<LogDTO> logs = new ArrayList<>();
            for (LogEntry entry : request.getEntriesList()) {
                LogDTO dto = new LogDTO();
                dto.setServiceName(entry.getServiceName());
                dto.setServiceInstance(entry.getServiceInstance());
                dto.setTraceId(entry.getTraceId());
                dto.setSpanId(entry.getSpanId());
                dto.setTimestamp(entry.getTimestamp());
                dto.setLevel(entry.getLevel().name());
                dto.setThread(entry.getThread());
                dto.setLogger(entry.getLogger());
                dto.setMessage(entry.getMessage());
                dto.setStackTrace(entry.getStackTrace());
                logs.add(dto);
            }

            logStorage.saveLogs(logs);
            logger.info("[Receiver] Saved {} logs", logs.size());

            responseObserver.onNext(LogReportResponse.newBuilder().setSuccess(true).build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            logger.error("[Receiver] Error saving logs", e);
            responseObserver.onNext(LogReportResponse.newBuilder()
                    .setSuccess(false)
                    .setMessage(e.getMessage())
                    .build());
            responseObserver.onCompleted();
        }
    }
}