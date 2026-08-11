package com.apm.agent.plugin.springmvc;

import com.apm.agent.config.AgentConfig;
import com.apm.agent.plugin.ApmPlugin;
import com.apm.agent.reporter.GRPCReporter;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;

/**
 * Spring MVC 插件 —— 拦截 DispatcherServlet.doDispatch 创建 Entry Span
 */
public class SpringMvcPlugin implements ApmPlugin {

    @Override
    public String name() {
        return "springmvc";
    }

    @Override
    public AgentBuilder defineTransform(AgentBuilder agentBuilder, AgentConfig config, GRPCReporter reporter) {
        return agentBuilder
                .type(ElementMatchers.named("org.springframework.web.servlet.DispatcherServlet"))
                .transform((builder, typeDescription, classLoader, protectionDomain) ->
                        builder.visit(
                                Advice.to(DispatcherAdvice.class)
                                        .on(ElementMatchers.named("doDispatch")
                                                .and(ElementMatchers.takesArguments(2)))
                        )
                )
                // 容器最外层请求边界：StandardWrapperValve.invoke 的 onExit 晚于所有日志（含容器 ERROR），
                // 此时清理 Log4j2TraceCache 与 MDC，防止 Tomcat 线程池复用导致 traceId 串号。
                .type(ElementMatchers.named("org.apache.catalina.core.StandardWrapperValve"))
                .transform((builder, typeDescription, classLoader, protectionDomain) ->
                        builder.visit(
                                Advice.to(ContainerCleanupAdvice.class)
                                        .on(ElementMatchers.named("invoke")
                                                .and(ElementMatchers.takesArguments(2)))
                        )
                );
    }
}
