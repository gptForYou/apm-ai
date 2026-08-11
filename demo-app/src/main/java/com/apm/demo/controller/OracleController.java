package com.apm.demo.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/oracle")
public class OracleController {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @GetMapping("/test")
    public Map<String, Object> testOracle() {
        Map<String, Object> result = new HashMap<>();
        try {
            // 测试连接
            Long timestamp = jdbcTemplate.queryForObject(
                    "SELECT SYSDATE FROM DUAL", Long.class);
            result.put("status", "ok");
            result.put("db_time", timestamp);
            result.put("message", "Oracle connection successful");
        } catch (Exception e) {
            result.put("status", "error");
            result.put("message", e.getMessage());
        }
        return result;
    }

    @GetMapping("/query")
    public Map<String, Object> queryOracle(@RequestParam(defaultValue = "SELECT * FROM V$VERSION") String sql) {
        Map<String, Object> result = new HashMap<>();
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
        Map<String, Object> result = new HashMap<>();
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("SELECT * FROM test_users");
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
        Map<String, Object> result = new HashMap<>();
        try {
            Map<String, Object> user = jdbcTemplate.queryForMap("SELECT * FROM test_users WHERE id = ?", id);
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
        Map<String, Object> result = new HashMap<>();
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("SELECT * FROM test_orders");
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
        Map<String, Object> result = new HashMap<>();
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT * FROM test_orders WHERE user_id = ?", userId);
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
        Map<String, Object> result = new HashMap<>();
        try {
            Map<String, Object> user = jdbcTemplate.queryForMap("SELECT * FROM test_users WHERE id = ?", userId);
            List<Map<String, Object>> orders = jdbcTemplate.queryForList(
                    "SELECT * FROM test_orders WHERE user_id = ?", userId);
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
        Map<String, Object> result = new HashMap<>();
        try {
            // 模拟慢查询
            jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ALL_OBJECTS", Long.class);
            result.put("status", "ok");
            result.put("message", "Slow query executed");
        } catch (Exception e) {
            result.put("status", "error");
            result.put("message", e.getMessage());
        }
        return result;
    }
}
