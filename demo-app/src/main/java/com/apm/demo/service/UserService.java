package com.apm.demo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/**
 * 用户服务 —— 使用 JdbcTemplate 查询 MySQL 数据库
 */
@Service
public class UserService {

    private static final Logger log = LoggerFactory.getLogger(UserService.class);

    private final JdbcTemplate jdbc;

    public UserService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 根据 ID 查询用户
     */
    public Map<String, Object> getUser(String userId) {
        log.info("[UserService] 查询用户, userId={}", userId);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, name, email, created_at FROM users WHERE id = ?", userId);
        if (rows.isEmpty()) {
            log.warn("[UserService] 用户不存在, userId={}", userId);
            throw new RuntimeException("用户不存在: " + userId);
        }
        return rows.get(0);
    }

    /**
     * 查询所有用户
     */
    public List<Map<String, Object>> listAllUsers() {
        return jdbc.queryForList("SELECT id, name, email FROM users ORDER BY id");
    }

    /**
     * 按姓名模糊查询
     */
    public List<Map<String, Object>> searchUsers(String keyword) {
        return jdbc.queryForList(
                "SELECT id, name, email FROM users WHERE name LIKE ?", "%" + keyword + "%");
    }
}
