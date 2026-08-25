package com.apm.server.storage.spi;

import com.apm.common.model.JvmMetricDTO;

import java.util.List;

/**
 * JVM 指标存储 SPI —— 各存储实现需实现此接口
 */
public interface JvmMetricStorage {

    /**
     * 保存一批 JVM 指标
     */
    void saveMetrics(List<JvmMetricDTO> metrics);

    /**
     * 按条件查询 JVM 指标时间序列
     *
     * @param startTime   起始时间(ms)
     * @param endTime     结束时间(ms)
     * @param serviceName 服务名过滤，可为 null 表示全部
     * @param name        指标名过滤，可为 null 表示全部
     * @param limit       条数限制
     * @param offset      偏移量
     */
    List<JvmMetricDTO> queryMetrics(long startTime, long endTime, String serviceName, String name, int limit, int offset);

    /**
     * 统计符合条件的指标总数
     */
    long countMetrics(long startTime, long endTime, String serviceName, String name);

    /**
     * 查询出现过 JVM 指标的服务名列表
     */
    List<String> listServices();

    /**
     * 初始化存储（建表等）
     */
    void init();

    /**
     * 删除 cutoffTime 之前的数据（TTL 清理）。
     * 默认实现为空，存储层按需覆盖。
     *
     * @param cutoffTime 截止时间戳（ms），小于此时间的数据将被删除
     */
    default void deleteBefore(long cutoffTime) {
        // 默认空实现，子类按需覆盖
    }
}