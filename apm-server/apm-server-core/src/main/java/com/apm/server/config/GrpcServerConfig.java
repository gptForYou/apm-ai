package com.apm.server.config;

import com.apm.server.analyzer.SpanEventHandler;
import com.apm.server.analyzer.SpanEventProducer;
import com.apm.server.receiver.LogReceiverService;
import com.apm.server.receiver.MetricReceiverService;
import com.apm.server.receiver.TraceReceiverService;
import com.apm.server.storage.spi.JvmMetricStorage;
import com.apm.server.storage.spi.LogStorage;
import com.apm.server.storage.spi.TraceStorage;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.annotation.PreDestroy;
import java.io.IOException;

/**
 * gRPC Server 配置 —— 启动 Agent 数据接收端口
 */
@Configuration
public class GrpcServerConfig {

    private static final Logger logger = LoggerFactory.getLogger(GrpcServerConfig.class);

    @Value("${apm.receiver.grpc-port:5299}")
    private int grpcPort;

    private Server grpcServer;

    @Bean
    public SpanEventHandler spanEventHandler(TraceStorage traceStorage) {
        return new SpanEventHandler(traceStorage);
    }

    @Bean(initMethod = "start", destroyMethod = "stop")
    public GrpcServerLauncher grpcServerLauncher(SpanEventProducer producer, LogStorage logStorage,
                                                 JvmMetricStorage jvmMetricStorage) {
        return new GrpcServerLauncher(producer, logStorage, jvmMetricStorage, grpcPort);
    }

    @Bean
    public SpanEventProducer spanEventProducer(SpanEventHandler handler) {
        return new SpanEventProducer(handler);
    }

    /**
     * gRPC Server 启动器
     */
    public static class GrpcServerLauncher {
        private final SpanEventProducer producer;
        private final LogStorage logStorage;
        private final JvmMetricStorage jvmMetricStorage;
        private final int port;
        private Server server;

        public GrpcServerLauncher(SpanEventProducer producer, LogStorage logStorage,
                                  JvmMetricStorage jvmMetricStorage, int port) {
            this.producer = producer;
            this.logStorage = logStorage;
            this.jvmMetricStorage = jvmMetricStorage;
            this.port = port;
        }

        public void start() throws IOException {
            TraceReceiverService traceService = new TraceReceiverService(producer);
            LogReceiverService logService = new LogReceiverService(logStorage);
            MetricReceiverService metricService = new MetricReceiverService(jvmMetricStorage);
            server = ServerBuilder.forPort(port)
                    .addService(traceService)
                    .addService(logService)
                    .addService(metricService)
                    .build()
                    .start();
            LoggerFactory.getLogger(GrpcServerLauncher.class)
                    .info("[Server] gRPC receiver started on port {}", port);
        }

        public void stop() {
            if (server != null) {
                server.shutdown();
            }
        }
    }
}
