package com.apm.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * APM Server 启动类
 * <p>
 * 包含：gRPC Receiver + OAP 引擎 + REST Query API + 内嵌 UI 静态资源
 */
@SpringBootApplication
@EnableAsync
public class ApmServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(ApmServerApplication.class, args);
    }
}
