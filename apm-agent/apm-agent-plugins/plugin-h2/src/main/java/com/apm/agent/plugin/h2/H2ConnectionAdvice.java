package com.apm.agent.plugin.h2;

import com.apm.agent.plugin.jdbc.DatabasePeerHolder;
import net.bytebuddy.asm.Advice;

import java.sql.Connection;
import java.util.Properties;

/**
 * ByteBuddy Advice —— 拦截 org.h2.Driver.connect 捕获数据库地址。
 * <p>
 * peer 格式：
 * - jdbc:h2:mem:dbname → h2:mem:dbname（内存库）
 * - jdbc:h2:tcp://host:port/path → h2:tcp://host:port/path
 * - jdbc:h2:file:path → h2:file:path
 * - jdbc:h2:./path → h2:./path
 */
public class H2ConnectionAdvice {

    private static final int MAX_PEER_LENGTH = 200;

    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void onGetConnection(
            @Advice.Argument(0) String url,
            @Advice.Return(readOnly = false) Connection connection) {
        if (url != null) {
            String peer = extractH2Peer(url);
            if (peer != null) {
                DatabasePeerHolder.set(peer);
            }
        }
    }

    static String extractH2Peer(String url) {
        if (url == null || url.isEmpty()) {
            return null;
        }
        try {
            String prefix = "jdbc:h2:";
            if (!url.startsWith(prefix)) {
                return null;
            }
            String rest = url.substring(prefix.length());
            // 去掉参数部分（;xxx）
            int semi = rest.indexOf(';');
            if (semi > 0) {
                rest = rest.substring(0, semi);
            }
            String peer = "h2:" + rest;
            return truncate(peer);
        } catch (Exception e) {
            return truncate(url);
        }
    }

    private static String truncate(String s) {
        if (s == null) return null;
        return s.length() > MAX_PEER_LENGTH ? s.substring(0, MAX_PEER_LENGTH) + "..." : s;
    }
}
