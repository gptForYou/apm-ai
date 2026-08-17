package com.apm.agent.plugin.httpclient;

import com.apm.agent.bytebuddy.ByteBuddyErrors;
import com.apm.agent.config.AgentConfig;
import com.apm.agent.plugin.ApmPlugin;
import com.apm.agent.reporter.GRPCReporter;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.utility.JavaModule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * HTTP 客户端插件 —— 拦截出站 HTTP 调用，注入链路上下文请求头并创建 HTTP Exit Span。
 * <p>
 * 覆盖三类主流客户端：
 * <ul>
 *   <li><b>Apache HttpClient 4.x</b>：{@code InternalHttpClient}/{@code AbstractHttpClient#doExecute}</li>
 *   <li><b>JDK HttpURLConnection</b>：RestTemplate 默认走此路径（{@code connect()}</li>
 *   <li><b>OkHttp 3.x/4.x</b>：{@code OkHttpClient#newCall} 注入请求头 + {@code RealCall#execute} 同步 Span</li>
 * </ul>
 */
public class HttpClientPlugin implements ApmPlugin {

    private static final Logger logger = LoggerFactory.getLogger(HttpClientPlugin.class);

    @Override
    public String name() {
        return "httpclient";
    }

    @Override
    public AgentBuilder defineTransform(AgentBuilder agentBuilder, AgentConfig config, GRPCReporter reporter) {
        HttpTraceHolder.setServiceName(config.getServiceName());
        logger.info("[APM-Agent][HttpClientPlugin] Loading... service={}", config.getServiceName());

        AgentBuilder builder = agentBuilder
                // 1. Apache HttpClient 4.x
                .type(ElementMatchers.nameStartsWith("org.apache.http.impl.client.")
                        .and(ElementMatchers.hasSuperType(ElementMatchers.named("org.apache.http.impl.client.AbstractHttpClient"))))
                .transform((builder1, typeDesc, cl, pd) -> builder1.visit(
                        Advice.to(ApacheHttpAdvice.class)
                                .on(ElementMatchers.named("doExecute")
                                        .and(ElementMatchers.takesArguments(3)))))

                // 2. JDK HttpURLConnection
                // 说明：父类 java.net.HttpURLConnection 加载早于 premain 安装的 transformer，
                //     且本 agent 不使用 retransformation，故父类（getResponseCode 所在）无法织入；
                //     改在子类（如 sun.net.www.protocol.http.HttpURLConnection）上拦截：
                //     - setRequestMethod 注入 + 建 Exit Span
                //     - connect 连接失败（如 Connection refused）在此抛出，负责补 error + 停止
                //     - getInputStream 成功路径补状态码 + 停止（失败路径也兜底）
                .type(ElementMatchers.hasSuperType(ElementMatchers.named("java.net.HttpURLConnection"))
                        .and(ElementMatchers.not(ElementMatchers.isAbstract())))
                .transform((builder1, typeDesc, cl, pd) -> builder1
                        .visit(Advice.to(HttpUrlConnectionInjectAdvice.class)
                                .on(ElementMatchers.named("setRequestMethod")
                                        .and(ElementMatchers.takesArguments(1))))
                        .visit(Advice.to(HttpUrlConnectionConnectAdvice.class)
                                .on(ElementMatchers.named("connect")
                                        .and(ElementMatchers.takesArguments(0))))
                        .visit(Advice.to(HttpUrlConnectionAdvice.class)
                                .on(ElementMatchers.named("getInputStream")
                                        .and(ElementMatchers.takesArguments(0)))));

        // 3. OkHttp 3.x/4.x（可能不存在，忽略即可）
        try {
            builder = builder
                    .type(ElementMatchers.named("okhttp3.OkHttpClient"))
                    .transform((b, typeDesc, cl, pd) -> b.visit(
                            Advice.to(OkHttpAdvice.class)
                                    .on(ElementMatchers.named("newCall")
                                            .and(ElementMatchers.takesArguments(1)))))
                    .type(ElementMatchers.hasSuperType(ElementMatchers.named("okhttp3.Call")))
                    .transform((b, typeDesc, cl, pd) -> b.visit(
                            Advice.to(OkHttpAdvice.class)
                                    .on(ElementMatchers.named("execute")
                                            .and(ElementMatchers.takesArguments(0)))));
        } catch (Throwable t) {
            logger.warn("[APM-Agent][HttpClientPlugin] OkHttp transform skipped: {}", t.getMessage());
        }

        return builder.with(new AgentBuilder.Listener() {
            @Override
            public void onDiscovery(String typeName, ClassLoader classLoader, JavaModule module, boolean loaded) {
            }

            @Override
            public void onTransformation(TypeDescription typeDesc, ClassLoader classLoader,
                    JavaModule module, boolean loaded, DynamicType dynamicType) {
            }

            @Override
            public void onIgnored(TypeDescription typeDesc, ClassLoader classLoader, JavaModule module, boolean loaded) {
            }

            @Override
            public void onError(String typeName, ClassLoader classLoader, JavaModule module, boolean loaded,
                    Throwable throwable) {
                if (!ByteBuddyErrors.isBenignResolveError(throwable)) {
                    logger.debug("[APM-Agent][HttpClientPlugin] ERROR: {} - {}", typeName, throwable.getMessage());
                }
            }

            @Override
            public void onComplete(String typeName, ClassLoader classLoader, JavaModule module, boolean loaded) {
            }
        });
    }
}
