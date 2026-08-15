package com.apm.agent;

import com.apm.agent.bytebuddy.PluginInstaller;
import com.apm.agent.config.AgentConfig;
import com.apm.agent.reporter.GRPCReporter;
import com.apm.agent.util.AgentDebugLog;
import com.apm.common.context.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.instrument.Instrumentation;

/**
 * Agent 入口 —— 通过 -javaagent 挂载
 * <p>
 * 使用方式：java -javaagent:/path/to/apm-agent.jar -Dapm.service_name=xxx -jar app.jar
 */
public class AgentBootstrap {

    private static final Logger logger = LoggerFactory.getLogger(AgentBootstrap.class);

    /**
     * JVM 启动时自动调用
     */
    public static void premain(String agentArgs, Instrumentation instrumentation) {
        // 初始化异步调试日志（路径可用 -Dapm.debug.log=xxx 覆盖）
        AgentDebugLog.init(System.getProperty("apm.debug.log"));
        AgentDebugLog.log("[AgentBootstrap] premain START, agentArgs=" + agentArgs);
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                AgentDebugLog.log("[UncaughtException] thread=" + t.getName() + " : " + e);
            } catch (Throwable ignore) {
            }
            try {
                AgentDebugLog.log("CAUSE_CHAIN:\n" + causeChainToString(e));
            } catch (Throwable ignore) {
            }
            try {
                AgentDebugLog.log("STACK:\n" + stackToString(e));
            } catch (Throwable ignore) {
                try {
                    AgentDebugLog.log("STACK_PRINT_FAILED, exception was: " + e);
                } catch (Throwable ignore2) {
                }
            }
        });
        try {
            logger.info("[APM-Agent] Starting...");

            // 1. 加载配置
            AgentConfig config = AgentConfig.load();
            logger.info("[APM-Agent] Service: {}, Backend: {}", config.getServiceName(), config.getBackendUrl());

            // 2. 启动 gRPC Reporter
            GRPCReporter reporter = new GRPCReporter(config);
            reporter.start();

            // 3. 设置全局 reporter（供 TraceContext span 完成时上报）
            TraceContext.setReporter(reporter);

            // 3.5 按需自attach Arthas（诊断模块），成功后地址随 Trace 上报
            com.apm.agent.arthas.ArthasStarter arthasStarter = new com.apm.agent.arthas.ArthasStarter(config);
            arthasStarter.start();
            reporter.setArthasUrlSupplier(arthasStarter::getHttpUrl);

            // 4. 安装 ByteBuddy 插件
            PluginInstaller.install(instrumentation, config, reporter);

            // 4. 注册 Shutdown Hook
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                logger.info("[APM-Agent] Shutting down...");
                reporter.shutdown();
            }));

            logger.info("[APM-Agent] Started successfully.");
        } catch (Exception e) {
            logger.error("[APM-Agent] Failed to start, agent disabled.", e);
        }
    }

    private static String stackToString(Throwable t) {
        try {
            StringBuilder sb = new StringBuilder();
            for (StackTraceElement el : t.getStackTrace()) {
                sb.append("    at ").append(el).append("\n");
            }
            return sb.toString();
        } catch (Throwable ignore) {
            return String.valueOf(t);
        }
    }

    private static String causeChainToString(Throwable t) {
        StringBuilder sb = new StringBuilder();
        Throwable cur = t;
        int depth = 0;
        while (cur != null && depth < 30) {
            sb.append(depth++).append(": ").append(cur).append("\n");
            cur = cur.getCause();
        }
        return sb.toString();
    }
}
