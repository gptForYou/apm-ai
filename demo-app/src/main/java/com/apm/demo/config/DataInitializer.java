package com.apm.demo.config;

import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 初始化 MySQL 数据库表结构，启动时执行一次
 */
@Component
public class DataInitializer implements CommandLineRunner {

    private final JdbcTemplate jdbc;

    public DataInitializer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(String... args) {
        // 创建表
        jdbc.execute("CREATE TABLE IF NOT EXISTS users (" +
                "id VARCHAR(32) PRIMARY KEY, " +
                "name VARCHAR(64) NOT NULL, " +
                "email VARCHAR(128), " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP" +
                ")");

        jdbc.execute("CREATE TABLE IF NOT EXISTS orders (" +
                "id VARCHAR(32) PRIMARY KEY, " +
                "user_id VARCHAR(32) NOT NULL, " +
                "product VARCHAR(128) NOT NULL, " +
                "amount DECIMAL(10,2), " +
                "status VARCHAR(16) DEFAULT 'PENDING', " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP" +
                ")");

        // 插入测试数据（如果不存在）
        jdbc.update("INSERT IGNORE INTO users (id, name, email) VALUES (?, ?, ?)",
                "U001", "张三", "zhangsan@example.com");
        jdbc.update("INSERT IGNORE INTO users (id, name, email) VALUES (?, ?, ?)",
                "U002", "李四", "lisi@example.com");
        jdbc.update("INSERT IGNORE INTO users (id, name, email) VALUES (?, ?, ?)",
                "U003", "王五", "wangwu@example.com");

        jdbc.update("INSERT IGNORE INTO orders (id, user_id, product, amount) VALUES (?, ?, ?, ?)",
                "ORD001", "U001", "iPhone 15", 7999.00);
        jdbc.update("INSERT IGNORE INTO orders (id, user_id, product, amount) VALUES (?, ?, ?, ?)",
                "ORD002", "U001", "AirPods Pro", 1899.00);
        jdbc.update("INSERT IGNORE INTO orders (id, user_id, product, amount) VALUES (?, ?, ?, ?)",
                "ORD003", "U002", "MacBook Air", 8999.00);

        System.out.println("[Demo] MySQL 数据库初始化完成，用户和订单数据已插入。");
    }
}
