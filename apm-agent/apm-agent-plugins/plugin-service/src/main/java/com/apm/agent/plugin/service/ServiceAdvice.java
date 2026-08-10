package com.apm.agent.plugin.service;

import net.bytebuddy.asm.Advice;
import java.time.LocalDateTime;

/**
 * ByteBuddy Advice —— 织入业务方法（@Service / @Controller）前后
 * <p>
 * 使用 Object + 反射访问 TraceContext，与 DispatcherAdvice 保持一致，
 * 避免 Advice ClassLoader 与应用 ClassLoader 之间的类解析冲突。
 */
public class ServiceAdvice {

    private static final String TC_CLASS = "com.apm.shaded.common.context.TraceContext";
    private static final String TC_CREATE_LOCAL = "createLocalSpan";
    private static final String TC_STOP = "stopSpan";
    private static final String TC_ACTIVE = "activeSpan";

    @Advice.OnMethodEnter(suppress = Throwable.class)
    public static Object onEnter(
            @Advice.Origin("#t") String className,
            @Advice.Origin("#m") String methodName) {

        if (className == null || methodName == null) {
            return null;
        }

        try {
            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            String operationName = className + "." + methodName;
            Object span = tcClass.getMethod(TC_CREATE_LOCAL, String.class)
                    .invoke(null, operationName);
            if (span == null) return null;

            // tag
            span.getClass().getMethod("tag", String.class, String.class)
                    .invoke(span, "method.name", methodName);
            span.getClass().getMethod("tag", String.class, String.class)
                    .invoke(span, "method.class", className);
            return span;
        } catch (Throwable e) {
            debugLog("[ServiceAdvice] onEnter ERROR for " + className + "." + methodName + " : " + e);
            return null;
        }
    }

    @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class)
    public static void onExit(
            @Advice.Enter Object span,
            @Advice.Thrown Throwable thrown) {

        if (span == null) return;

        try {
            if (thrown != null) {
                span.getClass().getMethod("errorOccurred", Throwable.class)
                        .invoke(span, thrown);
                span.getClass().getMethod("tag", String.class, String.class)
                        .invoke(span, "error.kind", thrown.getClass().getSimpleName());
                span.getClass().getMethod("tag", String.class, String.class)
                        .invoke(span, "error.class", thrown.getClass().getName());
                span.getClass().getMethod("tag", String.class, String.class)
                        .invoke(span, "error.message", thrown.getMessage() != null ? thrown.getMessage() : "null");
                span.getClass().getMethod("tag", String.class, String.class)
                        .invoke(span, "error.stack", stackToString(thrown));
            }

            Class<?> tcClass = Class.forName(TC_CLASS, false, ClassLoader.getSystemClassLoader());
            tcClass.getMethod(TC_STOP).invoke(null);
        } catch (Throwable e) {
            debugLog("[ServiceAdvice] onExit ERROR : " + e);
        }
    }

    private static String stackToString(Throwable t) {
        java.io.StringWriter sw = new java.io.StringWriter();
        java.io.PrintWriter pw = new java.io.PrintWriter(sw);
        for (Throwable cur = t; cur != null; cur = cur.getCause()) {
            pw.println(cur.toString());
            StackTraceElement[] frames = cur.getStackTrace();
            int limit = Math.min(frames.length, 20);
            for (int i = 0; i < limit; i++) {
                pw.println("    at " + frames[i]);
            }
            if (cur.getCause() != null) {
                pw.println("Caused by:");
            }
        }
        pw.flush();
        String stack = sw.toString();
        return stack.length() > 4000 ? stack.substring(0, 4000) : stack;
    }

    private static void debugLog(String msg) {
        try {
            java.io.File f = new java.io.File("E:/other/apm/apm/apm-debug.log");
            try (java.io.FileWriter fw = new java.io.FileWriter(f, true)) {
                fw.write(java.time.LocalDateTime.now() + " " + msg + "\n");
            }
        } catch (Exception ignore) {
        }
    }
}
