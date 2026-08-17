package com.apm.agent.plugin.redis.jedis;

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
 * Redis 追踪插件 —— 拦截 Spring Data Redis 的 Jedis 客户端（redis.clients.jedis）创建 CACHE Span。
 * <p>
 * Spring Data Redis 的 {@code org.springframework.data.redis.connection.jedis.JedisConnection}
 * 最终把命令委托给 Jedis 客户端执行，因此统一在 Jedis 底层连接类 {@code Connection} 埋点，
 * 可同时覆盖 {@code JedisConnection}/{@code Jedis}/{@code BinaryJedis}/{@code Client} 全部入口。
 * <p>
 * 拦截点：
 * <ul>
 *   <li>{@code Connection.sendCommand(ProtocolCommand, byte[]...)} —— 命令发送入口，创建 Exit Span，
 *       提取命令名（cmd.getRaw()）、key（首个参数）、peer（连接 host:port）</li>
 *   <li>{@code Connection.readProtocolWithCheckingBroken()} —— 命令响应读取（getStatusCodeReply/
 *       getBinaryBulkReply/getOne/getAll 等最终统一经此方法），结束 Span（覆盖完整网络往返耗时）</li>
 * </ul>
 * 兼容 Jedis 3.x（sendCommand(ProtocolCommand,...)）与 2.x（sendCommand(Protocol.Command,...)），
 * 通过反射读取命令名，避免在 Advice 字节码中直接引用 Jedis 类型。
 */
public class RedisJedisPlugin implements ApmPlugin {

    private static final Logger logger = LoggerFactory.getLogger(RedisJedisPlugin.class);

    @Override
    public String name() {
        return "redis";
    }

    @Override
    public AgentBuilder defineTransform(AgentBuilder agentBuilder, AgentConfig config, GRPCReporter reporter) {
        logger.info("[APM-Agent][RedisJedisPlugin] Loading...");

        return agentBuilder
                // 1. 命令发送：创建 Span
                //    Jedis 3.x: sendCommand(ProtocolCommand cmd, byte[]... args)
                //    Jedis 2.x: sendCommand(Protocol.Command cmd, byte[]... args)
                //    两种签名的第二个参数都是 byte[]...（编译为 byte[][]），统一按 Object 读取
                .type(ElementMatchers.nameStartsWith("redis.clients.jedis.")
                        .and(ElementMatchers.hasSuperType(ElementMatchers.named("redis.clients.jedis.Connection"))))
                .transform((builder, typeDesc, cl, pd) -> builder.visit(
                        Advice.to(RedisCommandAdvice.class)
                                .on(ElementMatchers.named("sendCommand")
                                        .and(ElementMatchers.takesArguments(2)))))
                // 2. 响应读取：结束 Span
                //    Jedis 3.x 的 Connection 中，所有单命令响应读取（getStatusCodeReply/
                //    getBinaryBulkReply/getIntegerReply 等）最终统一经过
                //    readProtocolWithCheckingBroken()（含 getOne/getAll），在此结束 Span
                //    可覆盖完整网络往返耗时
                .type(ElementMatchers.nameStartsWith("redis.clients.jedis.")
                        .and(ElementMatchers.hasSuperType(ElementMatchers.named("redis.clients.jedis.Connection"))))
                .transform((builder, typeDesc, cl, pd) -> builder.visit(
                        Advice.to(RedisReplyAdvice.class)
                                .on(ElementMatchers.named("readProtocolWithCheckingBroken"))))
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
                            logger.debug("[APM-Agent][RedisJedisPlugin] ERROR: {} - {}", typeName, throwable.getMessage());
                        }
                    }

                    @Override
                    public void onComplete(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                    }
                });
    }
}
