package com.apm.agent.bytebuddy;

import com.apm.agent.config.AgentConfig;
import com.apm.agent.plugin.ApmPlugin;
import com.apm.agent.reporter.GRPCReporter;
import com.apm.agent.util.AgentDebugLog;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.utility.JavaModule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.instrument.Instrumentation;
import java.util.ServiceLoader;

/**
 * 插件安装器 —— 通过 SPI 发现所有 ApmPlugin 并注册到 ByteBuddy。
 * <p>
 * 安装在线程池中异步执行，避免阻塞应用 main 启动；扫描 / transform 过程中产生的日志
 * 通过 {@link AgentDebugLog} 异步写盘，不在类加载热路径上做同步 I/O。
 */
public class PluginInstaller {

    private static final Logger logger = LoggerFactory.getLogger(PluginInstaller.class);

    /**
     * 异步执行安装，主线程（premain）立即返回。
     */
    public static void install(Instrumentation instrumentation, AgentConfig config, GRPCReporter reporter) {
        AgentDebugLog.log("[PluginInstaller] starting async install");
        Thread t = new Thread(() -> installSync(instrumentation, config, reporter), "apm-agent-installer");
        t.setDaemon(true);
        t.start();
    }

    private static void installSync(Instrumentation instrumentation, AgentConfig config, GRPCReporter reporter) {
        // 注意：不使用 RedefinitionStrategy.RETRANSFORMATION —— 重定义已加载类会使
        // JVM 反射机制缓存/生成的 sun.reflect.GeneratedMethodAccessorN 失效，
        // 抛 NoClassDefFoundError: sun/reflect/GeneratedMethodAccessorN。
        // premain 在应用 main 之前执行，Spring 等类都在 install 之后才加载，因此
        // 即使异步注册 transformer，默认策略也能覆盖后续加载的类。
        AgentBuilder agentBuilder = new AgentBuilder.Default()
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("com.apm.agent."))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("java.")
                        .and(net.bytebuddy.matcher.ElementMatchers.not(
                                net.bytebuddy.matcher.ElementMatchers.nameStartsWith("java.net.HttpURLConnection")))
                        .and(net.bytebuddy.matcher.ElementMatchers.not(
                                net.bytebuddy.matcher.ElementMatchers.nameStartsWith("java.net.URLConnection"))))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("jdk."))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("javax."))
                // org.apache.* 默认忽略，但必须放开 log4j2 采集插件要织入的 LoggerConfig
                //（org.apache.logging.log4j.core.config.LoggerConfig），否则日志采集永远不触发；
                // 同时放开 httpclient 插件要织入的 org.apache.http.impl.client.*
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("org.apache.")
                        .and(net.bytebuddy.matcher.ElementMatchers.not(
                                net.bytebuddy.matcher.ElementMatchers.nameStartsWith("org.apache.logging.log4j")))
                        .and(net.bytebuddy.matcher.ElementMatchers.not(
                                net.bytebuddy.matcher.ElementMatchers.nameStartsWith("org.apache.http."))))
                // sun.* 默认忽略，但必须放开 JDK HttpURLConnection 实现
                //（sun.net.www.protocol.http.HttpURLConnection / https），否则 httpclient 插件的
                // HttpUrlConnectionAdvice 永远不触发
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("sun.")
                        .and(net.bytebuddy.matcher.ElementMatchers.not(
                                net.bytebuddy.matcher.ElementMatchers.nameStartsWith("sun.net.www.protocol.http.")))
                        .and(net.bytebuddy.matcher.ElementMatchers.not(
                                net.bytebuddy.matcher.ElementMatchers.nameStartsWith("sun.net.www.protocol.https."))))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("com.sun."))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("com.google."))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("com.ibm."))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("org.ietf."))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("com.oracle."))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("com.zaxxer.hikari."))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("com.alibaba."))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("beetl."))
                // 模板引擎不插桩；org.beetl.sql.* 保留给 BeetlSqlPlugin
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("org.beetl.core."))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("org.beetl.ext."))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("org.reactivestreams."))
                // org.springframework.* 默认忽略，但必须放开 springmvc 插件要织入的
                // DispatcherServlet（spring-web 分发包）；其余 Spring 类不插桩。
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("org.springframework.")
                        .and(net.bytebuddy.matcher.ElementMatchers.not(
                                net.bytebuddy.matcher.ElementMatchers.named("org.springframework.web.servlet.DispatcherServlet"))))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("reactor."))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("com.mchange."))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("org.postgresql."))
                .ignore(net.bytebuddy.matcher.ElementMatchers.nameStartsWith("org.hibernate."));

        // SPI 发现插件
        ServiceLoader<ApmPlugin> plugins = ServiceLoader.load(ApmPlugin.class, AgentConfig.class.getClassLoader());
        int count = 0;

        for (ApmPlugin plugin : plugins) {
            if (config.isPluginDisabled(plugin.name())) {
                logger.info("[APM-Agent] Plugin disabled: {}", plugin.name());
                continue;
            }
            agentBuilder = plugin.defineTransform(agentBuilder, config, reporter);
            count++;
            logger.info("[APM-Agent] Plugin loaded: {}", plugin.name());
            AgentDebugLog.log("[APM-Agent] SPI found plugin: " + plugin.name());
        }

        agentBuilder.installOn(instrumentation);
        logger.info("[APM-Agent] {} plugins installed.", count);
        AgentDebugLog.log("[APM-Agent] " + count + " plugins installed.");
    }
}