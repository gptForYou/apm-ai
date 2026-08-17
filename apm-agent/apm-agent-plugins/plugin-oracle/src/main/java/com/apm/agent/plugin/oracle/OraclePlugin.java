package com.apm.agent.plugin.oracle;

import com.apm.agent.bytebuddy.ByteBuddyErrors;
import com.apm.agent.config.AgentConfig;
import com.apm.agent.plugin.ApmPlugin;
import com.apm.agent.plugin.jdbc.ExecuteAdvice;
import com.apm.agent.plugin.jdbc.PrepareStatementAdvice;
import com.apm.agent.plugin.jdbc.SetParamAdvice;
import com.apm.agent.plugin.jdbc.StatementExecuteAdvice;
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
 * Oracle 追踪插件 —— 拦截 Oracle JDBC 驱动（ojdbc6/8/11/14，thin 或 oci 模式）创建 DATABASE Span。
 * <p>
 * 拦截点：
 * <ul>
 *   <li>Driver.connect(String, Properties) —— 捕获 peer（含 host/port/service）到 DatabasePeerHolder</li>
 *   <li>Connection.prepareStatement(String) —— 捕获 SQL（复用 PrepareStatementAdvice）</li>
 *   <li>PreparedStatement.setXxx(int, value) —— 捕获绑定参数（复用 SetParamAdvice）</li>
 *   <li>PreparedStatement.execute*() —— 创建 Span（复用 ExecuteAdvice，db.type=oracle）</li>
 *   <li>Statement.execute*(String) —— 创建 Span（复用 StatementExecuteAdvice）</li>
 * </ul>
 */
public class OraclePlugin implements ApmPlugin {

    private static final Logger logger = LoggerFactory.getLogger(OraclePlugin.class);

    @Override
    public String name() {
        return "oracle";
    }

    /**
     * 将生成类版本提升到 Java 5，使 Advice 能内联到 Java 1.2 编译的 ojdbc14 老字节码上。
     * <p>
     * 老字节码(major=46)写入常量池需要更高版本特性，会抛
     * "Cannot write type to constant pool for class file version Java 2 (46)";
     * 升到 49(Java 5)既允许类字面量常量，又不强制 StackMapTable(避免 VerifyError)。
     * 详情见 {@link ClassFileVersionBump}。
     */
    private static DynamicType.Builder<?> ensureModernVersion(DynamicType.Builder<?> builder) {
        return builder.visit(new ClassFileVersionBump());
    }

    @Override
    public AgentBuilder defineTransform(AgentBuilder agentBuilder, AgentConfig config, GRPCReporter reporter) {
        logger.info("[APM-Agent][OraclePlugin] Loading...");

        return agentBuilder
                // 1. 拦截 Driver.connect 捕获数据库地址
                // 兼容新旧驱动：oracle.jdbc.driver.OracleDriver（deprecated）与 oracle.jdbc.OracleDriver
                .type(ElementMatchers.namedOneOf(
                                "oracle.jdbc.driver.OracleDriver",
                                "oracle.jdbc.OracleDriver"))
                .transform((builder, typeDesc, cl, pd) ->
                        ensureModernVersion(builder).visit(Advice.to(OracleConnectionAdvice.class)
                                .on(ElementMatchers.named("connect")
                                        .and(ElementMatchers.takesArguments(2))
                                        .and(ElementMatchers.takesArgument(0, String.class)))))
                // 2. 拦截 Connection.prepareStatement 捕获 SQL
                //    ojdbc8+ thin 实现类为 T4CConnection，老版本为 OracleConnection。
                //    hasSuperType 统一匹配 oracle.jdbc.* 下所有 Connection 实现
                .type(ElementMatchers.nameStartsWith("oracle.jdbc.")
                        .and(ElementMatchers.hasSuperType(ElementMatchers.named("java.sql.Connection"))))
                .transform((builder, typeDesc, cl, pd) ->
                        ensureModernVersion(builder).visit(Advice.to(PrepareStatementAdvice.class)
                                .on(ElementMatchers.named("prepareStatement")
                                        .and(ElementMatchers.takesArguments(1))
                                        .and(ElementMatchers.takesArgument(0, String.class)))))
                // 3. 拦截 PreparedStatement.execute* 创建 Span + setXxx 捕获参数
                //    排除内部方法（executeLarge*/executeInternal/executeForDescribe）避免嵌套重复 Span
                .type(ElementMatchers.nameStartsWith("oracle.jdbc.")
                        .and(ElementMatchers.hasSuperType(ElementMatchers.named("java.sql.PreparedStatement")))
                        .and(ElementMatchers.not(ElementMatchers.nameContains("Wrapper"))))
                .transform((builder, typeDesc, cl, pd) -> {
                    DynamicType.Builder<?> b = ensureModernVersion(builder);
                    return b.visit(Advice.to(ExecuteAdvice.class)
                                    .on(ElementMatchers.nameStartsWith("execute")
                                            .and(ElementMatchers.not(ElementMatchers.nameStartsWith("executeLarge")))
                                            .and(ElementMatchers.not(ElementMatchers.named("executeInternal")))
                                            .and(ElementMatchers.not(ElementMatchers.named("executeUpdateInternal")))
                                            .and(ElementMatchers.not(ElementMatchers.named("executeBatchInternal")))
                                            .and(ElementMatchers.not(ElementMatchers.named("executeForDescribe")))
                                            .and(ElementMatchers.not(ElementMatchers.named("executeForRows")))))
                            .visit(Advice.to(SetParamAdvice.class)
                                    .on(ElementMatchers.nameStartsWith("set")
                                            .and(ElementMatchers.not(ElementMatchers.named("setNull")))
                                            .and(ElementMatchers.takesArguments(2))
                                            .and(ElementMatchers.takesArgument(0, int.class))));
                })
                // 4. 拦截 Statement.executeQuery(String)/executeUpdate(String) 创建 Span
                //    兼容 ojdbc8+ 的 T4CStatement 与老版 OracleStatement
                .type(ElementMatchers.nameStartsWith("oracle.jdbc.")
                        .and(ElementMatchers.hasSuperType(ElementMatchers.named("java.sql.Statement")))
                        .and(ElementMatchers.not(ElementMatchers.hasSuperType(ElementMatchers.named("java.sql.PreparedStatement")))))
                .transform((builder, typeDesc, cl, pd) ->
                        ensureModernVersion(builder).visit(Advice.to(StatementExecuteAdvice.class)
                                .on(ElementMatchers.nameStartsWith("execute")
                                        .and(ElementMatchers.takesArguments(1))
                                        .and(ElementMatchers.takesArgument(0, String.class))
                                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("executeLarge"))))))
                .with(new AgentBuilder.Listener() {
                    @Override
                    public void onDiscovery(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                    }

                    @Override
                    public void onTransformation(TypeDescription typeDesc, ClassLoader classLoader,
                            JavaModule module, boolean loaded, DynamicType dynamicType) {
                        AgentDebugLog.log("[DEBUG-Oracle] Transformed: " + typeDesc.getName());
                    }

                    @Override
                    public void onIgnored(TypeDescription typeDesc, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                        AgentDebugLog.log("[DEBUG-Oracle] Ignored: " + typeDesc.getName());
                    }

                    @Override
                    public void onError(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded, Throwable throwable) {
                        if (!ByteBuddyErrors.isBenignResolveError(throwable)) {
                            AgentDebugLog.log("[DEBUG-Oracle] ERROR: " + typeName + " - " + throwable);
                            logger.debug("[APM-Agent][OraclePlugin] ERROR: {} - {}", typeName, throwable.getMessage());
                        }
                    }

                    @Override
                    public void onComplete(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                    }
                });
    }
}
