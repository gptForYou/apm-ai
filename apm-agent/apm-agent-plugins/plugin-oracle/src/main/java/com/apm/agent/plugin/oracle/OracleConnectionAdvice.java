package com.apm.agent.plugin.oracle;

import com.apm.agent.plugin.jdbc.DatabasePeerHolder;
import net.bytebuddy.asm.Advice;

import java.sql.Connection;

/**
 * ByteBuddy Advice —— 拦截 Oracle Driver.connect 捕获数据库地址。
 * <p>
 * peer 格式：oracle:host:port/service，便于拓扑识别数据库类型与实例。
 * 兼容 thin 连接串：{@code jdbc:oracle:thin:@//host:1521/service} 与
 * {@code jdbc:oracle:thin:@host:1521:SID}。
 */
public class OracleConnectionAdvice {

    private static final int MAX_PEER_LENGTH = 200;

    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void onGetConnection(
            @Advice.Argument(0) String url,
            @Advice.Return(readOnly = false) Connection connection) {
        if (url != null) {
            String peer = extractOraclePeer(url);
            if (peer != null) {
                DatabasePeerHolder.set(peer);
            }
        }
    }

    /**
     * 从 Oracle JDBC URL 提取 peer。
     * <p>
     * jdbc:oracle:thin:@//host:1521/service → oracle:host:1521/service
     * jdbc:oracle:thin:@host:1521:SID     → oracle:host:1521/SID
     */
    static String extractOraclePeer(String url) {
        if (url == null || url.isEmpty()) {
            return null;
        }
        try {
            // 兼容 jdbc:oracle:thin:user/pass@host:... 中可能出现的认证信息，取最后一个 @
            int atIndex = url.lastIndexOf('@');
            if (atIndex < 0) {
                return truncate(url);
            }
            String hostPart = url.substring(atIndex + 1);
            // 兼容 //host:port/service 写法
            if (hostPart.startsWith("//")) {
                hostPart = hostPart.substring(2);
            }

            int colon = hostPart.indexOf(':');
            String host = colon > 0 ? hostPart.substring(0, colon) : hostPart;
            String portAndDb = colon > 0 ? hostPart.substring(colon + 1) : "";
            int slash = portAndDb.indexOf('/');
            String port;
            String service;
            if (slash > 0) {
                // //host:1521/service 形式
                port = portAndDb.substring(0, slash);
                service = portAndDb.substring(slash + 1);
            } else {
                // host:1521:SID 形式
                int lastColon = portAndDb.lastIndexOf(':');
                if (lastColon > 0) {
                    port = portAndDb.substring(0, lastColon);
                    service = portAndDb.substring(lastColon + 1);
                } else {
                    port = portAndDb;
                    service = "";
                }
            }

            StringBuilder peer = new StringBuilder("oracle:");
            peer.append(host.isEmpty() ? "unknown" : host);
            if (!port.isEmpty()) {
                peer.append(':').append(port);
            }
            if (!service.isEmpty()) {
                peer.append('/').append(service);
            }
            return truncate(peer.toString());
        } catch (Exception e) {
            return truncate(url);
        }
    }

    private static String truncate(String s) {
        if (s == null) return null;
        return s.length() > MAX_PEER_LENGTH ? s.substring(0, MAX_PEER_LENGTH) + "..." : s;
    }
}