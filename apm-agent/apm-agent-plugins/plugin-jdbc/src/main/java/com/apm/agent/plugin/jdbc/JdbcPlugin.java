package com.apm.agent.plugin.jdbc;

import com.apm.agent.config.AgentConfig;
import com.apm.agent.plugin.ApmPlugin;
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
 * JDBC 追踪插件 —— 通过 ByteBuddy 拦截 JDBC 调用链
 * <p>
 * 拦截点：
 * <ul>
 *   <li>Connection.prepareStatement(String sql) —— 捕获 SQL 文本 (PrepareStatementAdvice)</li>
 *   <li>PreparedStatement.execute*() —— 创建 Span 并上报 (ExecuteAdvice)</li>
 * </ul>
 * Advice 类为 top-level 类（非内部类），避免 ByteBuddy 内联 Advice 时因跨 ClassLoader 访问
 * 合成 access$ 方法触发 IllegalAccessError。
 * <p>
 * SQL 通过独立的 JdbcSqlHolder 从 prepareStatement 传递到 execute 方法。
 * <p>
 * 注意：BeetlSQL 3.x 的 SQL 拦截由 BeetlSqlPlugin（BaseSQLExecutor.run）覆盖，
 * 本插件只处理通过 JdbcTemplate / 原生 JDBC 执行的 SQL。
 */
public class JdbcPlugin implements ApmPlugin {

    private static final Logger logger = LoggerFactory.getLogger(JdbcPlugin.class);

    @Override
    public String name() {
        return "jdbc";
    }

    /**
     * Java 5 (major 49) 之前的字节码常量池不足以承载 ByteBuddy Advice 织入所需的条目
     * （如 invokedynamic / MethodHandle 类型），直接跳过以规避
     * IllegalStateException: Cannot write type to constant pool。
     */
    private static boolean isOldBytecode(TypeDescription typeDesc, ClassLoader cl) {
        try {
            ClassFileVersion v = ClassFileVersion.of(typeDesc, ClassFileLocator.ForClassLoader.of(cl));
            return v.getMajorVersion() < 49;
        } catch (Throwable t) {
            return true; // 无法判定版本时保守跳过
        }
    }

    @Override
    public AgentBuilder defineTransform(AgentBuilder agentBuilder, AgentConfig config, GRPCReporter reporter) {
        logger.info("[APM-Agent][JdbcPlugin] Loading...");

        return agentBuilder
                // 1. 拦截 Connection.prepareStatement 捕获 SQL
                //    排除 mysql/h2：由专用插件（plugin-mysql / plugin-h2）处理，避免重复埋点
                .type(ElementMatchers.nameEndsWith("Connection")
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("java")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("com.zaxxer.hikari")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("com.mysql.")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("org.h2.")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("oracle.jdbc."))))
                .transform((builder, typeDesc, cl, pd) -> {
                    if (isOldBytecode(typeDesc, cl)) {
                        return builder;
                    }
                    return builder.visit(Advice.to(PrepareStatementAdvice.class)
                            .on(ElementMatchers.named("prepareStatement")
                                    .and(ElementMatchers.takesArguments(1))
                                    .and(ElementMatchers.takesArgument(0, String.class))));
                })
                // 2. 拦截 DriverManager.getConnection 和 DataSource.getConnection 捕获数据库地址
                .type(ElementMatchers.nameContains("Driver")
                        .and(ElementMatchers.hasSuperType(ElementMatchers.named("java.sql.Driver")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("java")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("com.mysql.")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("org.h2.")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("oracle.jdbc."))))
                .transform((builder, typeDesc, cl, pd) -> {
                    if (isOldBytecode(typeDesc, cl)) {
                        return builder;
                    }
                    return builder.visit(Advice.to(JdbcConnectionAdvice.class)
                            .on(ElementMatchers.named("connect")
                                    .and(ElementMatchers.takesArguments(2))
                                    .and(ElementMatchers.takesArgument(0, String.class))));
                })
                // 3. 拦截 PreparedStatement.execute* 创建 Span
                .type(ElementMatchers.nameEndsWith("PreparedStatement")
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("java")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("com.zaxxer.hikari")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("com.mysql.")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("org.h2.")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("oracle.jdbc."))))
                .transform((builder, typeDesc, cl, pd) -> {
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
                    }

                    @Override
                    public void onIgnored(TypeDescription typeDesc, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                    }

                    @Override
                    public void onError(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded, Throwable throwable) {
                        logger.debug("[APM-Agent][JdbcPlugin] ERROR: {} - {}", typeName, throwable.getMessage());
                    }

                    @Override
                    public void onComplete(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                    }
                });
    }
}
