package com.apm.demo.controller;

import com.apm.demo.service.OrderService;
import com.apm.demo.service.UserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * CRUD 测试控制器 —— 提供用户和订单的查询 / 新增 / 修改 / 删除接口，
 * 覆盖 ENTRY + DB EXIT（SELECT/INSERT/UPDATE/DELETE）的完整链路。
 */
@RestController
@RequestMapping("/api/crud")
public class CrudTestController {

    private static final Logger log = LoggerFactory.getLogger(CrudTestController.class);

    private final UserService userService;
    private final OrderService orderService;

    public CrudTestController(UserService userService, OrderService orderService) {
        this.userService = userService;
        this.orderService = orderService;
    }

    // ==================== 用户 ====================

    /** 查询所有用户 */
    @GetMapping("/users")
    public Map<String, Object> listUsers() {
        Map<String, Object> result = new HashMap<>();
        result.put("users", userService.listAllUsers());
        return result;
    }

    /** 查询单个用户 */
    @GetMapping("/users/{userId}")
    public Map<String, Object> getUser(@PathVariable String userId) {
        Map<String, Object> result = new HashMap<>();
        result.put("user", userService.getUser(userId));
        return result;
    }

    /** 新增用户 */
    @PostMapping("/users")
    public Map<String, Object> createUser(
            @RequestParam String name,
            @RequestParam String email) {
        log.info("[CrudTest] 新增用户, name={}, email={}", name, email);
        Map<String, Object> result = new HashMap<>();
        result.put("user", userService.createUser(name, email));
        return result;
    }

    /** 修改用户 */
    @PutMapping("/users/{userId}")
    public Map<String, Object> updateUser(
            @PathVariable String userId,
            @RequestParam String name,
            @RequestParam String email) {
        log.info("[CrudTest] 修改用户, userId={}", userId);
        Map<String, Object> result = new HashMap<>();
        result.put("user", userService.updateUser(userId, name, email));
        return result;
    }

    /** 删除用户（级联删除其订单） */
    @DeleteMapping("/users/{userId}")
    public Map<String, Object> deleteUser(@PathVariable String userId) {
        log.info("[CrudTest] 删除用户, userId={}", userId);
        return userService.deleteUser(userId);
    }

    // ==================== 订单 ====================

    /** 查询所有订单 */
    @GetMapping("/orders")
    public Map<String, Object> listOrders() {
        Map<String, Object> result = new HashMap<>();
        result.put("orders", orderService.listAllOrders());
        return result;
    }

    /** 查询单个订单 */
    @GetMapping("/orders/{orderId}")
    public Map<String, Object> getOrder(@PathVariable String orderId) {
        Map<String, Object> result = new HashMap<>();
        result.put("order", orderService.getOrder(orderId));
        return result;
    }

    /** 新增订单 */
    @PostMapping("/orders")
    public Map<String, Object> createOrder(
            @RequestParam String userId,
            @RequestParam String product,
            @RequestParam(defaultValue = "0") double amount) {
        log.info("[CrudTest] 新增订单, userId={}, product={}, amount={}", userId, product, amount);
        Map<String, Object> result = new HashMap<>();
        result.put("order", orderService.createOrder(userId, product, amount));
        return result;
    }

    /** 修改订单 */
    @PutMapping("/orders/{orderId}")
    public Map<String, Object> updateOrder(
            @PathVariable String orderId,
            @RequestParam String product,
            @RequestParam(defaultValue = "0") double amount,
            @RequestParam(defaultValue = "PENDING") String status) {
        log.info("[CrudTest] 修改订单, orderId={}", orderId);
        Map<String, Object> result = new HashMap<>();
        result.put("order", orderService.updateOrder(orderId, product, amount, status));
        return result;
    }

    /** 删除订单 */
    @DeleteMapping("/orders/{orderId}")
    public Map<String, Object> deleteOrder(@PathVariable String orderId) {
        log.info("[CrudTest] 删除订单, orderId={}", orderId);
        return orderService.deleteOrder(orderId);
    }

    // ==================== 通用 SQL 执行 ====================

    /**
     * 执行任意 SQL，用于验证不同语句（SELECT/INSERT/UPDATE/DELETE）的拦截。
     * GET /api/crud/execute?sql=SELECT * FROM users
     */
    @GetMapping("/execute")
    public Map<String, Object> executeSql(@RequestParam String sql) {
        log.info("[CrudTest] 执行 SQL: {}", sql);
        Map<String, Object> result = new HashMap<>();
        result.put("sql", sql);

        String trimmed = sql.trim().toUpperCase();
        if (trimmed.startsWith("SELECT")) {
            result.put("rows", orderService.executeQuery(sql));
        } else {
            int affected = orderService.executeUpdate(sql);
            result.put("affected", affected);
        }
        result.put("executed", true);
        return result;
    }
}
