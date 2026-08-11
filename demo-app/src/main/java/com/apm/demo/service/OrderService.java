package com.apm.demo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 订单服务 —— 使用 JdbcTemplate 查询和插入 MySQL 数据表
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final JdbcTemplate jdbc;
    private final UserService userService;

    public OrderService(JdbcTemplate jdbc, UserService userService) {
        this.jdbc = jdbc;
        this.userService = userService;
    }

    /**
     * 查询订单详情（含用户信息 JOIN 查询）
     */
    public Map<String, Object> getOrder(String orderId) {
        log.info("[OrderService] 查询订单开始, orderId={}", orderId);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT o.id, o.user_id, o.product, o.amount, o.status, " +
                        "u.name AS user_name, u.email AS user_email " +
                        "FROM orders o LEFT JOIN users u ON o.user_id = u.id " +
                        "WHERE o.id = ?", orderId);
        if (rows.isEmpty()) {
            log.warn("[OrderService] 订单不存在, orderId={}", orderId);
            throw new RuntimeException("订单不存在: " + orderId);
        }
        log.info("[OrderService] 查询订单完成, orderId={}, result={}", orderId, rows.get(0));
        return rows.get(0);
    }

    /**
     * 查询所有订单
     */
    public List<Map<String, Object>> listAllOrders() {
        return jdbc.queryForList(
                "SELECT id, user_id, product, amount, status, created_at FROM orders ORDER BY created_at DESC");
    }

    /**
     * 查询用户的所有订单
     */
    public List<Map<String, Object>> getOrdersByUser(String userId) {
        return jdbc.queryForList(
                "SELECT id, product, amount, status, created_at FROM orders WHERE user_id = ? ORDER BY created_at DESC",
                userId);
    }

    /**
     * 创建订单（INSERT 操作）
     */
    public Map<String, Object> createOrder(String userId, String product, double amount) {
        log.info("[OrderService] 创建订单开始, userId={}, product={}, amount={}", userId, product, amount);
        // 先验证用户存在
        userService.getUser(userId);

        String orderId = "ORD" + System.nanoTime() % 1000000;
        jdbc.update(
                "INSERT INTO orders (id, user_id, product, amount, status) VALUES (?, ?, ?, ?, ?)",
                orderId, userId, product, amount, "PENDING");

        Map<String, Object> result = jdbc.queryForMap(
                "SELECT id, user_id, product, amount, status, created_at FROM orders WHERE id = ?",
                orderId);
        log.info("[OrderService] 创建订单完成, orderId={}", orderId);
        return result;
    }

    /**
     * 统计订单数（聚合查询）
     */
    public Map<String, Object> countOrders(String userId) {
        return jdbc.queryForMap(
                "SELECT COUNT(*) AS total, COALESCE(SUM(amount), 0) AS total_amount FROM orders WHERE user_id = ?",
                userId);
    }

    /**
     * 修改订单
     */
    public Map<String, Object> updateOrder(String orderId, String product, Double amount, String status) {
        log.info("[OrderService] 修改订单开始, orderId={}", orderId);
        getOrder(orderId); // 校验订单存在

        jdbc.update(
                "UPDATE orders SET product = ?, amount = ?, status = ? WHERE id = ?",
                product, amount, status, orderId);

        Map<String, Object> result = jdbc.queryForMap(
                "SELECT id, user_id, product, amount, status, created_at FROM orders WHERE id = ?",
                orderId);
        log.info("[OrderService] 修改订单完成, orderId={}", orderId);
        return result;
    }

    /**
     * 删除订单
     */
    public Map<String, Object> deleteOrder(String orderId) {
        log.info("[OrderService] 删除订单开始, orderId={}", orderId);
        getOrder(orderId); // 校验订单存在

        int affected = jdbc.update("DELETE FROM orders WHERE id = ?", orderId);

        Map<String, Object> result = new java.util.HashMap<>();
        result.put("deleted", affected > 0);
        result.put("orderId", orderId);
        log.info("[OrderService] 删除订单完成, orderId={}, affected={}", orderId, affected);
        return result;
    }

    /**
     * 执行任意查询 SQL（仅供测试接口使用）
     */
    public List<Map<String, Object>> executeQuery(String sql) {
        return jdbc.queryForList(sql);
    }

    /**
     * 执行任意更新 SQL（INSERT/UPDATE/DELETE，仅供测试接口使用）
     */
    public int executeUpdate(String sql) {
        return jdbc.update(sql);
    }
}
