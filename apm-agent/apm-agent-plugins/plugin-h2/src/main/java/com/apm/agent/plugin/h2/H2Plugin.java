package com.apm.agent.plugin.h2;

import com.apm.agent.config.AgentConfig;
import com.apm.agent.plugin.ApmPlugin;
import com.apm.agent.plugin.jdbc.ExecuteAdvice;
import com.apm.agent.plugin.jdbc.PrepareStatementAdvice;
import com.apm.agent.reporter.GRPCReporter;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.ClassFileVersion;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.utility.JavaModule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * H2 追踪插件 —— 拦截 H2 驱动创建 DATABASE Span。
 * <p>
 * 与通用 plugin-jdbc 的分工：本插件只处理 {@code org.h2.*} 相关驱动类，
 * 通用插件在 defineTransform 中已排除 mysql/h2，避免重复埋点。
 * <p>
 * 拦截点：
 * <ul>
 *   <li>org.h2.Driver.connect(String, Properties) —— 捕获 peer 到 DatabasePeerHolder</li>
 *   <li>org.h2.jdbc.JdbcConnection.prepareStatement(String) —— 捕获 SQL（复用 PrepareStatementAdvice）</li>
 *   <li>org.h2.jdbc.JdbcPreparedStatement.execute*() —— 创建 Span（复用 ExecuteAdvice）</li>
 * </ul>
 */
public class H2Plugin implements ApmPlugin {

    private static final Logger logger = LoggerFactory.getLogger(H2Plugin.class);

    @Override
    public String name() {
        return "h2";
    }

    private static boolean isOldBytecode(TypeDescription typeDesc, ClassLoader cl) {
        try {
            ClassFileVersion v = ClassFileVersion.of(typeDesc, ClassFileLocator.ForClassLoader.of(cl));
            return v.getMajorVersion() < 49;
        } catch (Throwable t) {
            return true;
        }
    }

    @Override
    public AgentBuilder defineTransform(AgentBuilder agentBuilder, AgentConfig config, GRPCReporter reporter) {
        logger.info("[APM-Agent][H2Plugin] Loading...");

        return agentBuilder
                // 1. 拦截 org.h2.Driver.connect 捕获数据库地址
                .type(ElementMatchers.named("org.h2.Driver"))
                .transform((builder, typeDesc, cl, pd) -> {
                    logger.info("[APM-Agent][H2Plugin] TRANSFORMING: {}", typeDesc.getName());
                    if (isOldBytecode(typeDesc, cl)) {
                        return builder;
                    }
                    return builder.visit(Advice.to(H2ConnectionAdvice.class)
                            .on(ElementMatchers.named("connect")
                                    .and(ElementMatchers.takesArguments(2))
                                    .and(ElementMatchers.takesArgument(0, String.class))));
                })
                // 2. 拦截 org.h2.jdbc.JdbcConnection.prepareStatement 捕获 SQL
                .type(ElementMatchers.named("org.h2.jdbc.JdbcConnection"))
                .transform((builder, typeDesc, cl, pd) -> {
                    logger.info("[APM-Agent][H2Plugin] TRANSFORMING: {}", typeDesc.getName());
                    if (isOldBytecode(typeDesc, cl)) {
                        return builder;
                    }
                    return builder.visit(Advice.to(PrepareStatementAdvice.class)
                            .on(ElementMatchers.named("prepareStatement")
                                    .and(ElementMatchers.takesArguments(1))
                                    .and(ElementMatchers.takesArgument(0, String.class))));
                })
                // 3. 拦截 org.h2.jdbc.JdbcPreparedStatement.execute* 创建 Span
                .type(ElementMatchers.named("org.h2.jdbc.JdbcPreparedStatement"))
                .transform((builder, typeDesc, cl, pd) -> {
                    logger.info("[APM-Agent][H2Plugin] TRANSFORMING: {}", typeDesc.getName());
                    if (isOldBytecode(typeDesc, cl)) {
                        return builder;
                    }
                    return builder.visit(Advice.to(ExecuteAdvice.class)
                            .on(ElementMatchers.nameStartsWith("execute")));
                })
                .with(new AgentBuilder.Listener() {
                    @Override
                    public void onDiscovery(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                    }

                    @Override
                    public void onTransformation(TypeDescription typeDesc, ClassLoader classLoader,
                            JavaModule module, boolean loaded, DynamicType dynamicType) {
                        logger.info("[APM-Agent][H2Plugin] TRANSFORMED: {}", typeDesc.getName());
                        if (typeDesc.getName().startsWith("org.h2")) {
                            try {
                                dynamicType.saveIn(new java.io.File("/tmp/apm-h2-dump"));
                                logger.info("[APM-Agent][H2Plugin] saved {} to /tmp/apm-h2-dump", typeDesc.getName());
                            } catch (Throwable t) {
                                logger.info("[APM-Agent][H2Plugin] save failed: {}", t.getMessage());
                            }
                        }
                    }

                    @Override
                    public void onIgnored(TypeDescription typeDesc, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                    }

                    @Override
                    public void onError(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded, Throwable throwable) {
                        logger.info("[APM-Agent][H2Plugin] ERROR: {} - {}", typeName, throwable.getMessage());
                    }

                    @Override
                    public void onComplete(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                    }
                });
    }
}
