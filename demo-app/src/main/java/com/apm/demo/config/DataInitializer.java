package com.apm.demo.config;

import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.Locale;

/**
 * 初始化数据库表结构与测试数据，启动时执行一次。
 * <p>
 * 兼容 MySQL 与 Oracle 两种方言：根据 JDBC 元数据自动选择建表/类型语句。
 */
@Component
public class DataInitializer implements CommandLineRunner {

    private final JdbcTemplate jdbc;

    public DataInitializer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(String... args) {
        boolean oracle = isOracle();
        createTables(oracle);
        insertIfNotExists("U001", "张三", "zhangsan@example.com");
        insertIfNotExists("U002", "李四", "lisi@example.com");
        insertIfNotExists("U003", "王五", "wangwu@example.com");
        insertOrderIfNotExists("ORD001", "U001", "iPhone 15", 7999.00);
        insertOrderIfNotExists("ORD002", "U001", "AirPods Pro", 1899.00);
        insertOrderIfNotExists("ORD003", "U002", "MacBook Air", 8999.00);
        System.out.println("[Demo] 数据库初始化完成，用户和订单数据已插入。");
    }

    private boolean isOracle() {
        try (Connection conn = jdbc.getDataSource().getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            String product = meta.getDatabaseProductName();
            return product != null && product.toLowerCase(Locale.ROOT).contains("oracle");
        } catch (Exception e) {
            System.out.println("[Demo] 无法识别数据库类型，按 MySQL 处理: " + e.getMessage());
            return false;
        }
    }

    private void createTables(boolean oracle) {
        if (oracle) {
            createIfAbsent("users",
                    "CREATE TABLE users (" +
                            "id VARCHAR2(32) PRIMARY KEY, " +
                            "name VARCHAR2(64) NOT NULL, " +
                            "email VARCHAR2(128), " +
                            "created_at TIMESTAMP DEFAULT SYSTIMESTAMP)");
            createIfAbsent("orders",
                    "CREATE TABLE orders (" +
                            "id VARCHAR2(32) PRIMARY KEY, " +
                            "user_id VARCHAR2(32) NOT NULL, " +
                            "product VARCHAR2(128) NOT NULL, " +
                            "amount NUMBER(10,2), " +
                            "status VARCHAR2(16) DEFAULT 'PENDING', " +
                            "created_at TIMESTAMP DEFAULT SYSTIMESTAMP)");
        } else {
            createIfAbsent("users",
                    "CREATE TABLE IF NOT EXISTS users (" +
                            "id VARCHAR(32) PRIMARY KEY, " +
                            "name VARCHAR(64) NOT NULL, " +
                            "email VARCHAR(128), " +
                            "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            createIfAbsent("orders",
                    "CREATE TABLE IF NOT EXISTS orders (" +
                            "id VARCHAR(32) PRIMARY KEY, " +
                            "user_id VARCHAR(32) NOT NULL, " +
                            "product VARCHAR(128) NOT NULL, " +
                            "amount DECIMAL(10,2), " +
                            "status VARCHAR(16) DEFAULT 'PENDING', " +
                            "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        }
    }

    private void createIfAbsent(String table, String ddl) {
        try {
            jdbc.execute(ddl);
            System.out.println("[Demo] " + table + " 表创建成功");
        } catch (Exception e) {
            System.out.println("[Demo] " + table + " 表创建失败（可能已存在）: " + e.getMessage());
        }
    }

    private void insertIfNotExists(String id, String name, String email) {
        try {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM users WHERE id = ?", Integer.class, id);
            if (count == null || count == 0) {
                jdbc.update("INSERT INTO users (id, name, email) VALUES (?, ?, ?)",
                        id, name, email);
            }
        } catch (Exception e) {
            System.out.println("[Demo] 插入用户失败: " + e.getMessage());
        }
    }

    private void insertOrderIfNotExists(String id, String userId, String product, double amount) {
        try {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM orders WHERE id = ?", Integer.class, id);
            if (count == null || count == 0) {
                jdbc.update("INSERT INTO orders (id, user_id, product, amount) VALUES (?, ?, ?, ?)",
                        id, userId, product, amount);
            }
        } catch (Exception e) {
            System.out.println("[Demo] 插入订单失败: " + e.getMessage());
        }
    }
}
