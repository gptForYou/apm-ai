package com.apm.demo.controller;

import com.apm.demo.service.OrderService;
import com.apm.demo.service.UserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class OrderController {

    private static final Logger log = LoggerFactory.getLogger(OrderController.class);

    private final OrderService orderService;
    private final UserService userService;

    public OrderController(OrderService orderService, UserService userService) {
        this.orderService = orderService;
        this.userService = userService;
    }

    /** 查询订单（含 LEFT JOIN 数据库查询） */
    @GetMapping("/orders/{orderId}")
    public Map<String, Object> getOrder(@PathVariable String orderId) {
        log.info("[OrderController] 收到查询订单请求, orderId={}", orderId);
        Map<String, Object> result = new HashMap<>();
        result.put("order", orderService.getOrder(orderId));
        log.info("[OrderController] 查询订单请求完成, orderId={}", orderId);
        return result;
    }

    /** 查询用户的所有订单 */
    @GetMapping("/users/{userId}/orders")
    public Map<String, Object> getUserOrders(@PathVariable String userId) {
        Map<String, Object> result = new HashMap<>();
        result.put("user", userService.getUser(userId));
        result.put("orders", orderService.getOrdersByUser(userId));
        return result;
    }

    /** 创建订单（INSERT 数据库操作） */
    @PostMapping("/orders")
    public Map<String, Object> createOrder(
            @RequestParam String userId,
            @RequestParam String product,
            @RequestParam(defaultValue = "0") double amount) {
        Map<String, Object> result = new HashMap<>();
        result.put("order", orderService.createOrder(userId, product, amount));
        return result;
    }

    /** 统计订单 */
    @GetMapping("/users/{userId}/stats")
    public Map<String, Object> orderStats(@PathVariable String userId) {
        Map<String, Object> result = new HashMap<>();
        result.put("user", userService.getUser(userId));
        result.put("stats", orderService.countOrders(userId));
        return result;
    }

    /** 查询所有用户 */
    @GetMapping("/users")
    public Map<String, Object> listUsers() {
        Map<String, Object> result = new HashMap<>();
        result.put("users", userService.listAllUsers());
        return result;
    }

    /** 搜索用户 */
    @GetMapping("/users/search")
    public Map<String, Object> searchUsers(@RequestParam String keyword) {
        Map<String, Object> result = new HashMap<>();
        result.put("users", userService.searchUsers(keyword));
        return result;
    }

    /** 触发异常，验证 error span */
    @GetMapping("/orders/{orderId}/fault")
    public Map<String, Object> faultOrder(@PathVariable String orderId) {
        orderService.getOrder(orderId);
        throw new RuntimeException("模拟业务异常：订单不存在");
    }
}
