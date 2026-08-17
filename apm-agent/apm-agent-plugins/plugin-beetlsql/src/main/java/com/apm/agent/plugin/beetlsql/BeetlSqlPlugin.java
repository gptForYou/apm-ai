package com.apm.agent.plugin.beetlsql;

import com.apm.agent.bytebuddy.ByteBuddyErrors;
import com.apm.agent.config.AgentConfig;
import com.apm.agent.plugin.ApmPlugin;
import com.apm.agent.reporter.GRPCReporter;
import com.apm.agent.util.AgentDebugLog;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatcher;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.utility.JavaModule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * BeetlSQL 追踪插件 —— 拦截 org.beetl.sql.ext.DebugInterceptor#before 创建 Exit Span。
 * <p>
 * DebugInterceptor.before 是 BeetlSQL 每个 SQL 执行的统一入口，
 * 此时 executeContext.sqlId 和 sqlResult.jdbcSql 均已就绪。
 */
public class BeetlSqlPlugin implements ApmPlugin {

    private static final Logger logger = LoggerFactory.getLogger(BeetlSqlPlugin.class);

    private static final String DEBUG_INTERCEPTOR = "org.beetl.sql.ext.DebugInterceptor";
    private static final String BEFORE_METHOD = "before";

    static {
        // 注册 beetlsql 专属日志文件（异步，避免拖慢业务线程）
        AgentDebugLog.init(System.getProperty("beetlsql.debug.log"));
        try {
            Class.forName("com.apm.agent.plugin.beetlsql.BeetlSqlAdvice");
            debugLog("[DEBUG-BeetlSql] BeetlSqlAdvice pre-loaded OK");
        } catch (ClassNotFoundException e) {
            debugLog("[DEBUG-BeetlSql] FAILED to pre-load BeetlSqlAdvice: " + e.getMessage());
        }
    }

    @Override
    public String name() {
        return "beetlsql";
    }

    @Override
    public AgentBuilder defineTransform(AgentBuilder agentBuilder, AgentConfig config, GRPCReporter reporter) {
        debugLog("[DEBUG-BeetlSql] Plugin loading...");
        logger.info("[APM-Agent][BeetlSqlPlugin] Loading...");

        return agentBuilder
                .type(ElementMatchers.named(DEBUG_INTERCEPTOR))
                .transform((builder, typeDesc, cl, pd) -> {
                    debugLog("[DEBUG-BeetlSql] Matching type: " + typeDesc.getName()
                            + " loader=" + (cl != null ? cl.getClass().getSimpleName() : "null"));
                    for (MethodDescription md : typeDesc.getDeclaredMethods()) {
                        if (md.isPublic() && md.getName().equals(BEFORE_METHOD)) {
                            debugLog("[DEBUG-BeetlSql]   -> Binding advice to: "
                                    + md.getName() + "(" + md.getParameters().size() + " params)");
                            for (int i = 0; i < md.getParameters().size(); i++) {
                                debugLog("[DEBUG-BeetlSql]     param[" + i + "] = "
                                        + md.getParameters().get(i).getType());
                            }
                        }
                    }
                    return builder.visit(
                            Advice.to(BeetlSqlAdvice.class)
                                    .on(ElementMatchers.named(BEFORE_METHOD)));
                })
                .with(new AgentBuilder.Listener() {
                    @Override
                    public void onDiscovery(String typeName, ClassLoader classLoader, JavaModule module, boolean loaded) {}

                    @Override
                    public void onTransformation(TypeDescription typeDesc, ClassLoader classLoader,
                            JavaModule module, boolean loaded, DynamicType dynamicType) {
                        debugLog("[DEBUG-BeetlSql] Transformed: " + typeDesc.getName());
                    }

                    @Override
                    public void onIgnored(TypeDescription typeDesc, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                        if (typeDesc.getName().contains("DebugInterceptor")) {
                            debugLog("[DEBUG-BeetlSql] Ignored: " + typeDesc.getName());
                        }
                    }

                    @Override
                    public void onError(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded, Throwable throwable) {
                        if (!ByteBuddyErrors.isBenignResolveError(throwable)) {
                            debugLog("[DEBUG-BeetlSql] ERROR: " + typeName + " -> " + throwable.getMessage());
                        }
                    }

                    @Override
                    public void onComplete(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {}
                });
    }

    private static void debugLog(String msg) {
        AgentDebugLog.log(msg);
    }
}
