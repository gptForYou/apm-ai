package com.apm.agent.context;

/**
 * traceId 格式校验工具 —— 独立公共类（apm-agent-core）。
 * <p>
 * agent 统一使用 32 位十六进制（无横线）UUID 作为 traceId，与链路追踪一致。
 * 必须作为独立公有静态方法提供：若写成 Advice 类私有方法，ByteBuddy 内联后会抛
 * IllegalAccessError（见 {@link MdcUtil} 说明）。
 */
public final class TraceIdUtil {

    private TraceIdUtil() {
    }

    /** 判断是否为 32 位十六进制（agent 统一 UUID 格式，不含横线）。 */
    public static boolean isUuidHex(String s) {
        if (s == null || s.length() != 32) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F'))) {
                return false;
            }
        }
        return true;
    }
}