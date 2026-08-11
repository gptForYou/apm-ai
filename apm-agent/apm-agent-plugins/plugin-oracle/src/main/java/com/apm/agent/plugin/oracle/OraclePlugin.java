package com.apm.agent.plugin.oracle;

import com.apm.agent.config.AgentConfig;
import com.apm.agent.plugin.ApmPlugin;
import com.apm.agent.plugin.jdbc.ExecuteAdvice;
import com.apm.agent.plugin.jdbc.PrepareStatementAdvice;
import com.apm.agent.reporter.GRPCReporter;
import com.apm.agent.util.AgentDebugLog;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;

/**
 * Oracle 追踪插件 —— 拦截 Oracle JDBC 驱动（ojdbc14）创建 DATABASE Span。
 * <p>
 * 支持的驱动版本：ojdbc14（oracle.jdbc.driver.*）与新版（oracle.jdbc.*）。
 * <p>
 * 拦截点：
 * <ul>
 *   <li>Driver.connect(String, Properties) —— 捕获 peer（含 host/port/service）到 DatabasePeerHolder</li>
 *   <li>Connection.prepareStatement(String) —— 捕获 SQL（复用 PrepareStatementAdvice）</li>
 *   <li>PreparedStatement.execute*() —— 创建 Span（复用 ExecuteAdvice，db.type=oracle）</li>
 * </ul>
 */
public class OraclePlugin implements ApmPlugin {

    @Override
    public String name() {
        return "oracle";
    }

    @Override
    public AgentBuilder defineTransform(AgentBuilder agentBuilder, AgentConfig config, GRPCReporter reporter) {
        AgentDebugLog.log("[DEBUG-OraclePlugin] Oracle plugin loading...");

        return agentBuilder
                // 1. 拦截 Driver.connect 捕获数据库地址
                // 兼容新旧驱动：oracle.jdbc.driver.OracleDriver（deprecated）/ oracle.jdbc.OracleDriver
                .type(ElementMatchers.namedOneOf(
                                "oracle.jdbc.driver.OracleDriver",
                                "oracle.jdbc.OracleDriver"))
                .transform((builder, typeDesc, cl, pd) -> {
                    AgentDebugLog.log("[DEBUG-OraclePlugin] Transforming Driver: " + typeDesc.getName());
                    return builder.visit(Advice.to(OracleConnectionAdvice.class)
                            .on(ElementMatchers.named("connect")
                                    .and(ElementMatchers.takesArguments(2))
                                    .and(ElementMatchers.takesArgument(0, String.class))));
                })
                // 2. 拦截 Connection.prepareStatement 捕获 SQL
                // ojdbc14 的 Connection 实现类
                .type(ElementMatchers.namedOneOf(
                                "oracle.jdbc.driver.OracleConnection"))
                .transform((builder, typeDesc, cl, pd) -> {
                    AgentDebugLog.log("[DEBUG-OraclePlugin] Transforming Connection: " + typeDesc.getName());
                    return builder.visit(Advice.to(PrepareStatementAdvice.class)
                            .on(ElementMatchers.named("prepareStatement")
                                    .and(ElementMatchers.takesArguments(1))
                                    .and(ElementMatchers.takesArgument(0, String.class))));
                })
                // 3. 拦截 PreparedStatement.execute* 创建 Span
                // ojdbc14 的 PreparedStatement 实现类
                .type(ElementMatchers.namedOneOf(
                                "oracle.jdbc.driver.OraclePreparedStatement"))
                .transform((builder, typeDesc, cl, pd) -> {
                    AgentDebugLog.log("[DEBUG-OraclePlugin] Transforming PreparedStatement: " + typeDesc.getName());
                    return builder.visit(Advice.to(ExecuteAdvice.class)
                            .on(ElementMatchers.nameStartsWith("execute")));
                });
    }
}