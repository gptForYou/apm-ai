package com.apm.agent.plugin.mysql;

import com.apm.agent.plugin.jdbc.DatabasePeerHolder;
import net.bytebuddy.asm.Advice;

import java.sql.Connection;
import java.util.Properties;

/**
 * ByteBuddy Advice —— 拦截 MySQL Driver.connect 捕获数据库地址。
 * <p>
 * peer 格式：mysql:host:port/database，便于拓扑识别数据库类型与实例。
 */
public class MysqlConnectionAdvice {

    private static final int MAX_PEER_LENGTH = 200;

    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void onGetConnection(
            @Advice.Argument(0) String url,
            @Advice.Return(readOnly = false) Connection connection) {
        if (url != null) {
            String peer = extractMysqlPeer(url);
            if (peer != null) {
                DatabasePeerHolder.set(peer);
            }
        }
    }

    /**
     * 从 MySQL JDBC URL 提取 peer。
     * <p>
     * jdbc:mysql://host:port/db?params → mysql:host:port/db
     */
    static String extractMysqlPeer(String url) {
        if (url == null || url.isEmpty()) {
            return null;
        }
        try {
            int schemeEnd = url.indexOf("://");
            if (schemeEnd < 0) {
                return truncate(url);
            }

            String afterScheme = url.substring(schemeEnd + 3);

            // 跳过 user:pass@
            int atIndex = afterScheme.indexOf('@');
            if (atIndex >= 0) {
                afterScheme = afterScheme.substring(atIndex + 1);
            }

            // 提取 host:port/db（到 ? 或 ; 为止）
            String hostPort = afterScheme;
            int slashIndex = hostPort.indexOf('/');
            int questionIndex = hostPort.indexOf('?');
            int semicolonIndex = hostPort.indexOf(';');
            int endIndex = hostPort.length();
            if (slashIndex > 0) endIndex = Math.min(endIndex, slashIndex);
            if (questionIndex > 0) endIndex = Math.min(endIndex, questionIndex);
            if (semicolonIndex > 0) endIndex = Math.min(endIndex, semicolonIndex);
            hostPort = hostPort.substring(0, endIndex);

            // 提取数据库名
            String db = "";
            if (slashIndex > 0) {
                String dbRaw = afterScheme.substring(slashIndex + 1);
                int q = dbRaw.indexOf('?');
                int semi = dbRaw.indexOf(';');
                int dbEnd = dbRaw.length();
                if (q > 0) dbEnd = Math.min(dbEnd, q);
                if (semi > 0) dbEnd = Math.min(dbEnd, semi);
                db = dbRaw.substring(0, dbEnd);
            }

            String peer = "mysql:" + hostPort;
            if (!db.isEmpty()) {
                peer += "/" + db;
            }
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
