package com.apm.agent.plugin.mysql;

import com.apm.agent.bytebuddy.ByteBuddyErrors;
import com.apm.agent.config.AgentConfig;
import com.apm.agent.plugin.ApmPlugin;
import com.apm.agent.plugin.jdbc.ExecuteAdvice;
import com.apm.agent.plugin.jdbc.PrepareStatementAdvice;
import com.apm.agent.plugin.jdbc.SetParamAdvice;
import com.apm.agent.plugin.jdbc.StatementExecuteAdvice;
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
 * MySQL 追踪插件 —— 拦截 MySQL Connector/J 驱动（5.x / 8.x）创建 DATABASE Span。
 * <p>
 * 与通用 plugin-jdbc 的分工：本插件只处理 {@code com.mysql.*} 相关驱动类，
 * 通用插件在 defineTransform 中已排除 mysql/h2，避免重复埋点。
 * <p>
 * 拦截点：
 * <ul>
 *   <li>Driver.connect(String, Properties) —— 捕获 peer（含库名）到 DatabasePeerHolder</li>
 *   <li>Connection.prepareStatement(String) —— 捕获 SQL（复用 PrepareStatementAdvice）</li>
 *   <li>PreparedStatement.execute*() —— 创建 Span（复用 ExecuteAdvice）</li>
 * </ul>
 */
public class MysqlPlugin implements ApmPlugin {

    private static final Logger logger = LoggerFactory.getLogger(MysqlPlugin.class);

    @Override
    public String name() {
        return "mysql";
    }

    private static boolean isOldBytecode(TypeDescription typeDesc, ClassLoader cl) {
        try {
            ClassFileVersion v = ClassFileVersion.of(typeDesc, ClassFileLocator.ForClassLoader.of(cl));
            return v.getMajorVersion() < 45;
        } catch (Throwable t) {
            return true;
        }
    }

    @Override
    public AgentBuilder defineTransform(AgentBuilder agentBuilder, AgentConfig config, GRPCReporter reporter) {
        logger.info("[APM-Agent][MysqlPlugin] Loading...");

        return agentBuilder
                // 1. 拦截 Driver.connect 捕获数据库地址
                .type(ElementMatchers.nameContains("mysql")
                        .and(ElementMatchers.hasSuperType(ElementMatchers.named("java.sql.Driver"))))
                .transform((builder, typeDesc, cl, pd) -> {
                    if (isOldBytecode(typeDesc, cl)) {
                        return builder;
                    }
                    return builder.visit(Advice.to(MysqlConnectionAdvice.class)
                            .on(ElementMatchers.named("connect")
                                    .and(ElementMatchers.takesArguments(2))
                                    .and(ElementMatchers.takesArgument(0, String.class))));
                })
                // 2. 拦截 Connection.prepareStatement 捕获 SQL
                //    MySQL 8.x 的 Connection 实现类是 com.mysql.cj.jdbc.ConnectionImpl（以 Impl 结尾），
                //    5.x 是 com.mysql.jdbc.Connection（以 Connection 结尾），用 hasSuperType 统一匹配
                .type(ElementMatchers.nameStartsWith("com.mysql.")
                        .and(ElementMatchers.hasSuperType(ElementMatchers.named("java.sql.Connection"))))
                .transform((builder, typeDesc, cl, pd) -> {
                    if (isOldBytecode(typeDesc, cl)) {
                        return builder;
                    }
                    return builder.visit(Advice.to(PrepareStatementAdvice.class)
                            .on(ElementMatchers.named("prepareStatement")
                                    .and(ElementMatchers.takesArguments(1))
                                    .and(ElementMatchers.takesArgument(0, String.class))));
                })
                // 3. 拦截 PreparedStatement.execute* 创建 Span
                //    排除 executeInternal（executeQuery 内部调用它，会重复创建嵌套 Span）
                .type(ElementMatchers.nameStartsWith("com.mysql.")
                        .and(ElementMatchers.nameEndsWith("PreparedStatement")))
                .transform((builder, typeDesc, cl, pd) -> {
                    if (isOldBytecode(typeDesc, cl)) {
                        return builder;
                    }
                    return builder.visit(Advice.to(ExecuteAdvice.class)
                                    .on(ElementMatchers.nameStartsWith("execute")
                                            .and(ElementMatchers.not(ElementMatchers.nameStartsWith("executeLarge")))
                                            .and(ElementMatchers.not(ElementMatchers.named("executeInternal")))
                                            .and(ElementMatchers.not(ElementMatchers.named("executeUpdateInternal")))
                                            .and(ElementMatchers.not(ElementMatchers.named("executeBatchInternal")))))
                            .visit(Advice.to(SetParamAdvice.class)
                                    .on(ElementMatchers.nameStartsWith("set")
                                            .and(ElementMatchers.not(ElementMatchers.named("setNull")))
                                            .and(ElementMatchers.takesArguments(2))
                                            .and(ElementMatchers.takesArgument(0, int.class))));
                })
                // 4. 拦截 Statement.executeQuery(String)/executeUpdate(String) 创建 Span
                //    JdbcTemplate.queryForList(sql)/update(sql) 无参重载走 createStatement 路径，
                //    SQL 直接作为方法参数传入，由 StatementExecuteAdvice 处理。
                //    takesArguments(1)+takesArgument(0,String.class) 精确匹配公开入口，
                //    自动排除 executeBatch/executeUpdateInternal 等内部方法。
                .type(ElementMatchers.nameStartsWith("com.mysql.")
                        .and(ElementMatchers.nameEndsWith("StatementImpl")))
                .transform((builder, typeDesc, cl, pd) -> {
                    if (isOldBytecode(typeDesc, cl)) {
                        return builder;
                    }
                    return builder.visit(Advice.to(StatementExecuteAdvice.class)
                            .on(ElementMatchers.nameStartsWith("execute")
                                    .and(ElementMatchers.takesArguments(1))
                                    .and(ElementMatchers.takesArgument(0, String.class))
                                    .and(ElementMatchers.not(ElementMatchers.nameStartsWith("executeLarge")))));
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
                        if (!ByteBuddyErrors.isBenignResolveError(throwable)) {
                            logger.debug("[APM-Agent][MysqlPlugin] ERROR: {} - {}", typeName, throwable.getMessage());
                        }
                    }

                    @Override
                    public void onComplete(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                    }
                });
    }
}
