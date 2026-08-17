package com.apm.agent.plugin.jdbc;

import com.apm.agent.bytebuddy.ByteBuddyErrors;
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
 * JDBC 杩借釜鎻掍欢 鈥斺€?閫氳繃 ByteBuddy 鎷︽埅 JDBC 璋冪敤閾?
 * <p>
 * 鎷︽埅鐐癸細
 * <ul>
 *   <li>Connection.prepareStatement(String sql) 鈥斺€?鎹曡幏 SQL 鏂囨湰 (PrepareStatementAdvice)</li>
 *   <li>PreparedStatement.execute*() 鈥斺€?鍒涘缓 Span 骞朵笂鎶?(ExecuteAdvice)</li>
 * </ul>
 * Advice 绫讳负 top-level 绫伙紙闈炲唴閮ㄧ被锛夛紝閬垮厤 ByteBuddy 鍐呰仈 Advice 鏃跺洜璺?ClassLoader 璁块棶
 * 鍚堟垚 access$ 鏂规硶瑙﹀彂 IllegalAccessError銆?
 * <p>
 * SQL 閫氳繃鐙珛鐨?JdbcSqlHolder 浠?prepareStatement 浼犻€掑埌 execute 鏂规硶銆?
 * <p>
 * 娉ㄦ剰锛欱eetlSQL 3.x 鐨?SQL 鎷︽埅鐢?BeetlSqlPlugin锛圔aseSQLExecutor.run锛夎鐩栵紝
 * 鏈彃浠跺彧澶勭悊閫氳繃 JdbcTemplate / 鍘熺敓 JDBC 鎵ц鐨?SQL銆?
 */
public class JdbcPlugin implements ApmPlugin {

    private static final Logger logger = LoggerFactory.getLogger(JdbcPlugin.class);

    @Override
    public String name() {
        return "jdbc";
    }

    /**
     * Java 5 (major 49) 涔嬪墠鐨勫瓧鑺傜爜甯搁噺姹犱笉瓒充互鎵胯浇 ByteBuddy Advice 缁囧叆鎵€闇€鐨勬潯鐩?
     * 锛堝 invokedynamic / MethodHandle 绫诲瀷锛夛紝鐩存帴璺宠繃浠ヨ閬?
     * IllegalStateException: Cannot write type to constant pool銆?
     */
    private static boolean isOldBytecode(TypeDescription typeDesc, ClassLoader cl) {
        try {
            ClassFileVersion v = ClassFileVersion.of(typeDesc, ClassFileLocator.ForClassLoader.of(cl));
            return v.getMajorVersion() < 45;
        } catch (Throwable t) {
            return true; // 鏃犳硶鍒ゅ畾鐗堟湰鏃朵繚瀹堣烦杩?
        }
    }

    @Override
    public AgentBuilder defineTransform(AgentBuilder agentBuilder, AgentConfig config, GRPCReporter reporter) {
        logger.info("[APM-Agent][JdbcPlugin] Loading...");

        return agentBuilder
                // 1. 拦截 Connection.prepareStatement 捕获 SQL
                //    排除 mysql/oracle：由专用插件处理，避免重复埋点；H2/其他驱动由本插件处理
                .type(ElementMatchers.nameEndsWith("Connection")
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("java")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("com.zaxxer.hikari")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("com.mysql.")))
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
                // 2. 拦截 Driver.connect 捕获数据库地址
                .type(ElementMatchers.nameContains("Driver")
                        .and(ElementMatchers.hasSuperType(ElementMatchers.named("java.sql.Driver")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("java")))
                        .and(ElementMatchers.not(ElementMatchers.nameStartsWith("com.mysql.")))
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
                        if (!ByteBuddyErrors.isBenignResolveError(throwable)) {
                            logger.debug("[APM-Agent][JdbcPlugin] ERROR: {} - {}", typeName, throwable.getMessage());
                        }
                    }

                    @Override
                    public void onComplete(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                    }
                });
    }
}

