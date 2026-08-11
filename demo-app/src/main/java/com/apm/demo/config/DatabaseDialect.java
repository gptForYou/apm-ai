package com.apm.demo.config;

import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.Locale;

/**
 * 数据库方言工具 —— 判断当前数据源类型（MySQL / Oracle / 其他）。
 */
public final class DatabaseDialect {

    private DatabaseDialect() {
    }

    public static boolean isOracle(JdbcTemplate jdbcTemplate) {
        try (Connection conn = jdbcTemplate.getDataSource().getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            String product = meta.getDatabaseProductName();
            return product != null && product.toLowerCase(Locale.ROOT).contains("oracle");
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isMySQL(JdbcTemplate jdbcTemplate) {
        try (Connection conn = jdbcTemplate.getDataSource().getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            String product = meta.getDatabaseProductName();
            return product != null && product.toLowerCase(Locale.ROOT).contains("mysql");
        } catch (Exception e) {
            return false;
        }
    }
}
