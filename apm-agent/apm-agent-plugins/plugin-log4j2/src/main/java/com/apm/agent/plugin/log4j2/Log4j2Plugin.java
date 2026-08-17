package com.apm.agent.plugin.log4j2;

import com.apm.agent.bytebuddy.ByteBuddyErrors;
import com.apm.agent.config.AgentConfig;
import com.apm.agent.plugin.ApmPlugin;
import com.apm.agent.reporter.GRPCReporter;
import com.apm.agent.util.AgentDebugLog;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.utility.JavaModule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Log4j2 日志采集插件 —— 拦截 org.apache.logging.log4j.core.config.LoggerConfig#log(LogEvent)。
 * <p>
 * LoggerConfig#log 是 Log4j2 每个已启用日志事件的统一出口（无论同步/异步、级别、Logger），
 * 在此织入可捕获全部级别日志及异常堆栈。
 */
public class Log4j2Plugin implements ApmPlugin {

    private static final Logger logger = LoggerFactory.getLogger(Log4j2Plugin.class);

    private static final String LOGGER_CONFIG = "org.apache.logging.log4j.core.config.LoggerConfig";
    private static final String ASYNC_LOGGER_CONFIG = "org.apache.logging.log4j.core.async.AsyncLoggerConfig";
    private static final String ASYNC_LOGGER_CONTEXT = "org.apache.logging.log4j.core.async.AsyncLoggerContext";
    private static final String LOG_METHOD = "log";

    static {
        try {
            Class.forName("com.apm.agent.plugin.log4j2.Log4j2Advice");
            Class.forName("com.apm.agent.plugin.log4j2.Log4j2SqlWriter");
            Class.forName("com.apm.agent.plugin.log4j2.Log4j2ReporterHolder");
            AgentDebugLog.log("[DEBUG-Log4j2] Log4j2 advice/sql-writer/reporter pre-loaded OK");
        } catch (ClassNotFoundException e) {
            AgentDebugLog.log("[DEBUG-Log4j2] FAILED to pre-load log4j2 plugin classes: " + e.getMessage());
        }
    }

    @Override
    public String name() {
        return "log4j2";
    }

    private String serviceInstance(AgentConfig config) {
        try {
            return config.getServiceName() + "@" + java.net.InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return config.getServiceName() + "@unknown";
        }
    }

    @Override
    public AgentBuilder defineTransform(AgentBuilder agentBuilder, AgentConfig config, GRPCReporter reporter) {
        Log4j2SqlWriter.init();
        Log4j2ReporterHolder.init(reporter, config.getServiceName(), serviceInstance(config));
        AgentDebugLog.log("[DEBUG-Log4j2] Plugin init, writer=" + Log4j2SqlWriter.filePath());

        return agentBuilder
                .type(ElementMatchers.namedOneOf(LOGGER_CONFIG, ASYNC_LOGGER_CONFIG, ASYNC_LOGGER_CONTEXT))
                .transform((builder, typeDesc, cl, pd) -> {
                    try {
                        AgentDebugLog.logNoisy("[DEBUG-Log4j2] Matching type: " + typeDesc.getName()
                                + " loader=" + (cl != null ? cl.getClass().getSimpleName() : "null"));
                        StringBuilder sb = new StringBuilder();
                        for (net.bytebuddy.description.method.MethodDescription md : typeDesc.getDeclaredMethods()) {
                            if (md.getName().equals(LOG_METHOD)) {
                                sb.append(md.getName()).append("(")
                                        .append(md.getParameters().asTypeList().asErasures())
                                        .append(")vis=").append(md.isVisibleTo(typeDesc))
                                        .append(";");
                            }
                        }
                        AgentDebugLog.logNoisy("[DEBUG-Log4j2] log methods in " + typeDesc.getName() + " : " + sb);
                        return builder.visit(Advice.to(Log4j2Advice.class)
                                .on(ElementMatchers.named(LOG_METHOD)
                                        .and(ElementMatchers.takesArgument(0, ElementMatchers.named("org.apache.logging.log4j.core.LogEvent")))));
                    } catch (Throwable t) {
                        AgentDebugLog.log("[DEBUG-Log4j2] bind advice ERROR: " + t);
                        return builder;
                    }
                })
                .with(new AgentBuilder.Listener() {
                    @Override
                    public void onDiscovery(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                        AgentDebugLog.logNoisy("[DEBUG-Log4j2] Discovery: " + typeName
                                + " loaded=" + loaded + " loader="
                                + (classLoader != null ? classLoader.getClass().getSimpleName() : "null"));
                    }

                    @Override
                    public void onTransformation(TypeDescription typeDesc, ClassLoader classLoader,
                            JavaModule module, boolean loaded, DynamicType dynamicType) {
                        AgentDebugLog.logNoisy("[DEBUG-Log4j2] Transformed: " + typeDesc.getName()
                                + " loader=" + (classLoader != null ? classLoader.getClass().getSimpleName() : "null")
                                + " loaded=" + loaded);
                    }

                    @Override
                    public void onIgnored(TypeDescription typeDesc, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                        AgentDebugLog.logNoisy("[DEBUG-Log4j2] Ignored: " + typeDesc.getName());
                    }

                    @Override
                    public void onError(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded, Throwable throwable) {
                        if (!ByteBuddyErrors.isBenignResolveError(throwable)) {
                            AgentDebugLog.log("[DEBUG-Log4j2] ERROR: " + typeName + " -> " + throwable);
                            logger.debug("[APM-Agent][Log4j2Plugin] ERROR: {} - {}", typeName, throwable.getMessage());
                        }
                    }

                    @Override
                    public void onComplete(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                        AgentDebugLog.logNoisy("[DEBUG-Log4j2] Complete: " + typeName);
                    }
                });
    }
}