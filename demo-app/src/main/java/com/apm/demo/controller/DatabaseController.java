package com.apm.demo.controller;

import com.apm.demo.config.DatabaseDialect;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 数据库测试控制器 —— 兼容 MySQL 与 Oracle。
 * <p>
 * 针对方言相关的 SQL（时间、系统表）按数据库类型自动选择；普通表查询两种数据库通用。
 */
@RestController
@RequestMapping("/api/db")
public class DatabaseController {

    private final JdbcTemplate jdbcTemplate;

    public DatabaseController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/test")
    public Map<String, Object> testDb() {
        Map<String, Object> result = new java.util.HashMap<>();
        try {
            String timeSql = DatabaseDialect.isOracle(jdbcTemplate) ? "SELECT SYSDATE FROM DUAL" : "SELECT NOW()";
            Object dbTime = jdbcTemplate.queryForObject(timeSql, Object.class);
            result.put("status", "ok");
            result.put("db_time", String.valueOf(dbTime));
            result.put("message", "Database connection successful");
        } catch (Exception e) {
            result.put("status", "error");
            result.put("message", e.getMessage());
        }
        return result;
    }

    @GetMapping("/query")
    public Map<String, Object> query(@RequestParam(defaultValue = "SELECT * FROM users") String sql) {
        Map<String, Object> result = new java.util.HashMap<>();
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql);
            result.put("status", "ok");
            result.put("rows", rows);
            result.put("count", rows.size());
        } catch (Exception e) {
            result.put("status", "error");
            result.put("message", e.getMessage());
        }
        return result;
    }

    @GetMapping("/users")
    public Map<String, Object> listUsers() {
        Map<String, Object> result = new java.util.HashMap<>();
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("SELECT * FROM users");
            result.put("status", "ok");
            result.put("users", rows);
            result.put("count", rows.size());
        } catch (Exception e) {
            result.put("status", "error");
            result.put("message", e.getMessage());
        }
        return result;
    }

    @GetMapping("/users/{id}")
    public Map<String, Object> getUserById(@PathVariable String id) {
        Map<String, Object> result = new java.util.HashMap<>();
        try {
            Map<String, Object> user = jdbcTemplate.queryForMap("SELECT * FROM users WHERE id = ?", id);
            result.put("status", "ok");
            result.put("user", user);
        } catch (Exception e) {
            result.put("status", "error");
            result.put("message", e.getMessage());
        }
        return result;
    }

    @GetMapping("/orders")
    public Map<String, Object> listOrders() {
        Map<String, Object> result = new java.util.HashMap<>();
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("SELECT * FROM orders");
            result.put("status", "ok");
            result.put("orders", rows);
            result.put("count", rows.size());
        } catch (Exception e) {
            result.put("status", "error");
            result.put("message", e.getMessage());
        }
        return result;
    }

    @GetMapping("/orders/{userId}")
    public Map<String, Object> getOrdersByUserId(@PathVariable String userId) {
        Map<String, Object> result = new java.util.HashMap<>();
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT * FROM orders WHERE user_id = ?", userId);
            result.put("status", "ok");
            result.put("orders", rows);
            result.put("count", rows.size());
        } catch (Exception e) {
            result.put("status", "error");
            result.put("message", e.getMessage());
        }
        return result;
    }

    @GetMapping("/user-orders")
    public Map<String, Object> getUserWithOrders(@RequestParam String userId) {
        Map<String, Object> result = new java.util.HashMap<>();
        try {
            Map<String, Object> user = jdbcTemplate.queryForMap("SELECT * FROM users WHERE id = ?", userId);
            List<Map<String, Object>> orders = jdbcTemplate.queryForList(
                    "SELECT * FROM orders WHERE user_id = ?", userId);
            result.put("status", "ok");
            result.put("user", user);
            result.put("orders", orders);
            result.put("order_count", orders.size());
        } catch (Exception e) {
            result.put("status", "error");
            result.put("message", e.getMessage());
        }
        return result;
    }

    @GetMapping("/slow")
    public Map<String, Object> slowQuery() {
        Map<String, Object> result = new java.util.HashMap<>();
        try {
            String sql = DatabaseDialect.isOracle(jdbcTemplate)
                    ? "SELECT COUNT(*) FROM ALL_OBJECTS"
                    : "SELECT COUNT(*) FROM information_schema.tables";
            jdbcTemplate.queryForObject(sql, Long.class);
            result.put("status", "ok");
            result.put("message", "Slow query executed");
        } catch (Exception e) {
            result.put("status", "error");
            result.put("message", e.getMessage());
        }
        return result;
    }
}
