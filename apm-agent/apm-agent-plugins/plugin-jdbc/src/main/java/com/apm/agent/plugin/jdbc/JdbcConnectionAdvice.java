package com.apm.agent.plugin.jdbc;

import net.bytebuddy.asm.Advice;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;

/**
 * ByteBuddy Advice —— 拦截数据库连接获取，捕获数据库地址信息
 * <p>
 * 拦截点：
 * <ul>
 *   <li>DriverManager.getConnection(url, info) —— 从 URL 提取数据库地址</li>
 *   <li>DataSource.getConnection() —— 通过 Connection 获取 MetaData URL</li>
 * </ul>
 * <p>
 * 捕获的 peer 地址存入 DatabasePeerHolder，供 ExecuteAdvice 使用。
 */
public class JdbcConnectionAdvice {

    private static final int MAX_PEER_LENGTH = 200;

    /**
     * 拦截 DriverManager.getConnection(String url, Properties info)
     */
    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void onGetConnection(
            @Advice.Argument(0) String url,
            @Advice.Return(readOnly = false) Connection connection) {
        if (url != null) {
            String peer = extractPeerFromUrl(url);
            if (peer != null) {
                DatabasePeerHolder.set(peer);
            }
        }
    }

    /**
     * 拦截 DataSource.getConnection() 和 DataSource.getConnection(String username, String password)
     * 通过返回的 Connection 获取 MetaData 中的 URL
     */
    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void onDataSourceGetConnection(
            @Advice.This Object dataSource,
            @Advice.Return(readOnly = false) Connection connection) {
        if (connection != null && DatabasePeerHolder.get() == null) {
            try {
                String url = connection.getMetaData().getURL();
                if (url != null) {
                    String peer = extractPeerFromUrl(url);
                    if (peer != null) {
                        DatabasePeerHolder.set(peer);
                    }
                }
            } catch (SQLException e) {
                // 无法获取 MetaData 时忽略
            } catch (Exception e) {
                // 某些 DataSource 实现可能抛出其他异常
            }
        }
    }

    /**
     * 从 JDBC URL 中提取数据库地址
     * <p>
     * 支持的格式：
     * - jdbc:mysql://host:port/database → host:port
     * - jdbc:postgresql://host:port/database → host:port
     * - jdbc:oracle:thin:@host:port:SID → host:port
     * - jdbc:sqlserver://host:port;databaseName=xxx → host:port
     * - jdbc:h2:xxx → 保留原 URL
     */
    static String extractPeerFromUrl(String url) {
        if (url == null || url.isEmpty()) {
            return null;
        }

        try {
            String lower = url.toLowerCase();

            // MySQL / PostgreSQL / MariaDB
            // jdbc:mysql://host:port/database?params
            if (lower.startsWith("jdbc:mysql:") || lower.startsWith("jdbc:postgresql:") ||
                lower.startsWith("jdbc:mariadb:")) {
                return extractHostPortFromStandardUrl(url);
            }

            // Oracle
            // jdbc:oracle:thin:@host:port:SID 或 jdbc:oracle:thin:@//host:port/service
            if (lower.startsWith("jdbc:oracle:")) {
                return extractOraclePeer(url);
            }

            // SQL Server
            // jdbc:sqlserver://host:port;databaseName=xxx
            if (lower.startsWith("jdbc:sqlserver:")) {
                return extractHostPortFromStandardUrl(url);
            }

            // H2 / SQLite 等嵌入式数据库 —— 返回简短标识
            if (lower.startsWith("jdbc:h2:")) {
                return extractH2Peer(url);
            }

            if (lower.startsWith("jdbc:sqlite:")) {
                return "sqlite:" + url.substring("jdbc:sqlite:".length());
            }

            // 通用处理：尝试提取 host:port
            return extractHostPortFromStandardUrl(url);

        } catch (Exception e) {
            return truncate(url);
        }
    }

    private static String extractHostPortFromStandardUrl(String url) {
        // 找到 :// 之后的内容
        int schemeEnd = url.indexOf("://");
        if (schemeEnd < 0) {
            return truncate(url);
        }

        String afterScheme = url.substring(schemeEnd + 3);

        // 跳过可能的用户信息 user:pass@
        int atIndex = afterScheme.indexOf('@');
        if (atIndex >= 0) {
            afterScheme = afterScheme.substring(atIndex + 1);
        }

        // 提取 host:port 部分（到 / 或 ? 或 ; 或 :SID 为止）
        String hostPort = afterScheme;
        int slashIndex = hostPort.indexOf('/');
        int questionIndex = hostPort.indexOf('?');
        int semicolonIndex = hostPort.indexOf(';');
        int endIndex = hostPort.length();

        if (slashIndex > 0) endIndex = Math.min(endIndex, slashIndex);
        if (questionIndex > 0) endIndex = Math.min(endIndex, questionIndex);
        if (semicolonIndex > 0) endIndex = Math.min(endIndex, semicolonIndex);

        hostPort = hostPort.substring(0, endIndex);

        return hostPort.isEmpty() ? truncate(url) : hostPort;
    }

    private static String extractOraclePeer(String url) {
        // jdbc:oracle:thin:@host:port:SID 或 jdbc:oracle:thin:@//host:port/service
        int atIndex = url.indexOf('@');
        if (atIndex < 0) {
            return truncate(url);
        }

        String afterAt = url.substring(atIndex + 1);

        // 处理 //host:port/service 格式
        if (afterAt.startsWith("//")) {
            afterAt = afterAt.substring(2);
            int slashIndex = afterAt.indexOf('/');
            if (slashIndex > 0) {
                return afterAt.substring(0, slashIndex);
            }
            return afterAt;
        }

        // 处理 host:port:SID 格式
        int colonIndex = afterAt.lastIndexOf(':');
        if (colonIndex > 0) {
            return afterAt.substring(0, colonIndex);
        }

        return afterAt;
    }

    private static String extractH2Peer(String url) {
        // jdbc:h2:mem:testdb 或 jdbc:h2:tcp://host:port/path 或 jdbc:h2:file:path
        String lower = url.toLowerCase();
        String rest = url.substring("jdbc:h2:".length());
        // 去掉连接参数（; 或 ? 之后），如 mem:apm_demo;DB_CLOSE_DELAY=-1 → mem:apm_demo
        int semi = rest.indexOf(';');
        int question = rest.indexOf('?');
        if (semi >= 0) rest = rest.substring(0, semi);
        else if (question >= 0) rest = rest.substring(0, question);
        if (lower.contains(":mem:")) {
            return "h2:mem:" + rest.substring(rest.indexOf(':') + 1);
        }
        if (lower.contains(":tcp:")) {
            return extractHostPortFromStandardUrl(url);
        }
        if (lower.contains(":file:")) {
            return "h2:file:" + rest.substring(rest.indexOf(':') + 1);
        }
        return "h2:" + rest;
    }

    private static String truncate(String s) {
        if (s == null) return null;
        return s.length() > MAX_PEER_LENGTH ? s.substring(0, MAX_PEER_LENGTH) + "..." : s;
    }
}
