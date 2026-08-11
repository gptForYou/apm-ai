package com.apm.demo.config;

import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 初始化 Oracle 数据库表结构，启动时执行一次
 */
//@Component
public class DataInitializer implements CommandLineRunner {

    private final JdbcTemplate jdbc;

    public DataInitializer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(String... args) {
        // 创建 test_users 表
        try {
            jdbc.execute("CREATE TABLE test_users (" +
                    "id VARCHAR2(32) PRIMARY KEY, " +
                    "name VARCHAR2(64) NOT NULL, " +
                    "email VARCHAR2(128), " +
                    "created_at TIMESTAMP DEFAULT SYSTIMESTAMP)");
            System.out.println("[Demo] test_users 表创建成功");
        } catch (Exception e) {
            System.out.println("[Demo] test_users 表已存在: " + e.getMessage());
        }

        // 创建 test_orders 表
        try {
            jdbc.execute("CREATE TABLE test_orders (" +
                    "id VARCHAR2(32) PRIMARY KEY, " +
                    "user_id VARCHAR2(32) NOT NULL, " +
                    "product VARCHAR2(128) NOT NULL, " +
                    "amount NUMBER(10,2), " +
                    "status VARCHAR2(16) DEFAULT 'PENDING', " +
                    "created_at TIMESTAMP DEFAULT SYSTIMESTAMP)");
            System.out.println("[Demo] test_orders 表创建成功");
        } catch (Exception e) {
            System.out.println("[Demo] test_orders 表已存在: " + e.getMessage());
        }

        // 插入测试数据（忽略重复）
        insertIfNotExists("U001", "张三", "zhangsan@example.com");
        insertIfNotExists("U002", "李四", "lisi@example.com");
        insertIfNotExists("U003", "王五", "wangwu@example.com");

        insertOrderIfNotExists("ORD001", "U001", "iPhone 15", 7999.00);
        insertOrderIfNotExists("ORD002", "U001", "AirPods Pro", 1899.00);
        insertOrderIfNotExists("ORD003", "U002", "MacBook Air", 8999.00);

        System.out.println("[Demo] Oracle 数据库初始化完成，用户和订单数据已插入。");
    }

    private void insertIfNotExists(String id, String name, String email) {
        try {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM test_users WHERE id = ?", Integer.class, id);
            if (count == null || count == 0) {
                jdbc.update("INSERT INTO test_users (id, name, email) VALUES (?, ?, ?)",
                        id, name, email);
            }
        } catch (Exception e) {
            System.out.println("[Demo] 插入用户失败: " + e.getMessage());
        }
    }

    private void insertOrderIfNotExists(String id, String userId, String product, double amount) {
        try {
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM test_orders WHERE id = ?", Integer.class, id);
            if (count == null || count == 0) {
                jdbc.update("INSERT INTO test_orders (id, user_id, product, amount) VALUES (?, ?, ?, ?)",
                        id, userId, product, amount);
            }
        } catch (Exception e) {
            System.out.println("[Demo] 插入订单失败: " + e.getMessage());
        }
    }
}
