package com.apm.agent.plugin.service;

import com.apm.agent.bytebuddy.ByteBuddyErrors;
import com.apm.agent.config.AgentConfig;
import com.apm.agent.plugin.ApmPlugin;
import com.apm.agent.reporter.GRPCReporter;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.description.annotation.AnnotationDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.utility.JavaModule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;

/**
 * Service 方法追踪插件 —— 拦截 @Service / @Controller 标注类的公开方法
 * <p>
 * 扫描包路径通过配置项 <b>apm.agent.scan.packages</b> 指定（逗号分隔），
 * 例如：{@code -Dapm.agent.scan.packages=com.example,com.yourapp}
 * 若不配置则默认扫描 com.* 包。
 */
public class ServicePlugin implements ApmPlugin {

    private static final Logger logger = LoggerFactory.getLogger(ServicePlugin.class);

    @Override
    public String name() {
        return "service";
    }

    @Override
    public AgentBuilder defineTransform(AgentBuilder agentBuilder, AgentConfig config, GRPCReporter reporter) {
        String scanPackages = config.getScanPackages();

        logger.info("[APM-Agent][ServicePlugin] Scan packages: {}",
                scanPackages != null && !scanPackages.trim().isEmpty()
                        ? Arrays.toString(scanPackages.split(","))
                        : "com.* (default)");

        return agentBuilder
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
                            logger.debug("[APM-Agent][ServicePlugin] Error for {}: {}", typeName, throwable.getMessage());
                        }
                    }

                    @Override
                    public void onComplete(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded) {
                    }
                })
                // 只在配置的扫描包前缀内做类型匹配，不要用 .type(any())，
                // 否则 ByteBuddy 会对 JVM 中每一个类（含 gretty/Groovy 框架运行时）触发
                // transform，干扰其反射求性生成（GeneratedMethodAccessor），导致
                // NoClassDefFoundError。
                .type(scanPackageMatcher(scanPackages))
                .transform((b, typeDesc, cl, pd) -> {
                    try {
                        return doTransform(b, typeDesc, cl, pd, config);
                    } catch (Throwable t) {
                        logger.warn("[APM-Agent][ServicePlugin] Transform failed for {}: {}", typeDesc.getName(), t.toString());
                        return b;
                    }
                });
    }

    /**
     * 按配置的扫描包前缀构造类型匹配器（而非匹配所有类）。
     */
    private net.bytebuddy.matcher.ElementMatcher.Junction<net.bytebuddy.description.type.TypeDescription> scanPackageMatcher(String scanPackages) {
        if (scanPackages == null || scanPackages.trim().isEmpty()) {
            // 未配置扫描包时不匹配任何类，避免误伤框架运行时
            return ElementMatchers.none();
        }
        net.bytebuddy.matcher.ElementMatcher.Junction<net.bytebuddy.description.type.TypeDescription> matcher = ElementMatchers.none();
        for (String pkg : scanPackages.split(",")) {
            String prefix = pkg.trim();
            if (!prefix.isEmpty()) {
                matcher = matcher.or(ElementMatchers.nameStartsWith(prefix));
            }
        }
        return matcher;
    }

    /**
     * 判断类名是否匹配配置的扫描包前缀
     */
    private boolean matchesScanPackages(String className, String scanPackages) {
        if (scanPackages == null || scanPackages.trim().isEmpty()) {
            // 默认：匹配 com.* 包
            return className.startsWith("com.");
        }
        for (String pkg : scanPackages.split(",")) {
            if (className.startsWith(pkg.trim())) {
                return true;
            }
        }
        return false;
    }

    private net.bytebuddy.dynamic.DynamicType.Builder<?> doTransform(
            net.bytebuddy.dynamic.DynamicType.Builder<?> b,
            TypeDescription typeDesc,
            ClassLoader cl,
            JavaModule module,
            AgentConfig config) {
        String className = typeDesc.getName();

        if (!matchesScanPackages(className, config.getScanPackages())) {
            return b;
        }

        if (className.contains("$")) {
            return b;
        }

        boolean isAnnotated = false;
        try {
            for (AnnotationDescription annotation : typeDesc.getDeclaredAnnotations()) {
                String annotationName = annotation.getAnnotationType().getActualName();
                if ("org.springframework.stereotype.Service".equals(annotationName)
                        || "org.springframework.stereotype.Controller".equals(annotationName)
                        || "org.springframework.web.bind.annotation.RestController".equals(annotationName)) {
                    isAnnotated = true;
                    break;
                }
            }
        } catch (Exception e) {
            logger.debug("[APM-Agent][ServicePlugin] Annotation check failed for {}: {}",
                    className, e.getMessage());
        }

        if (!isAnnotated) {
            return b;
        }

        // logger.info("[APM-Agent][ServicePlugin] Intercepted: {}", className);

        return b.visit(
                net.bytebuddy.asm.Advice.to(ServiceAdvice.class)
                        .on(ElementMatchers.isPublic()
                                .and(ElementMatchers.not(ElementMatchers.isConstructor()))
                                .and(ElementMatchers.not(ElementMatchers.isStatic())))
        );
    }
}
