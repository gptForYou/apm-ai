package com.apm.server.storage.spi;

import com.apm.common.model.LogDTO;

import java.util.List;

/**
 * 日志存储 SPI —— 各存储实现需实现此接口
 */
public interface LogStorage {

    /**
     * 保存一批日志
     */
    void saveLogs(List<LogDTO> logs);

    /**
     * 按条件查询日志列表
     *
     * @param startTime   起始时间
     * @param endTime     结束时间
     * @param service     服务名过滤，可为 null 表示全部
     * @param level       日志级别过滤，可为 null 表示全部
     * @param traceId     traceId 模糊搜索，可为 null
     * @param limit       条数限制
     * @param offset      偏移量
     */
    List<LogDTO> queryLogs(long startTime, long endTime, String service, String level, String traceId, int limit, int offset);

    /**
     * 按条件查询日志列表（带内容模糊搜索）。
     *
     * @param startTime   起始时间
     * @param endTime     结束时间
     * @param service     服务名过滤，可为 null 表示全部
     * @param level       日志级别过滤，可为 null 表示全部
     * @param traceId     traceId 模糊搜索，可为 null
     * @param content     日志内容（message）模糊搜索，可为 null 表示不限制
     * @param limit       条数限制
     * @param offset      偏移量
     * @return 日志列表；命中内容搜索时高亮片段置于 {@link LogDTO#getHighlightedMessage()}。
     */
    default List<LogDTO> queryLogs(long startTime, long endTime, String service, String level, String traceId,
                                   String content, int limit, int offset) {
        return queryLogs(startTime, endTime, service, level, traceId, limit, offset);
    }

    /**
     * 统计符合条件的日志总数（带内容模糊搜索）
     */
    default long countLogs(long startTime, long endTime, String service, String level, String traceId, String content) {
        return countLogs(startTime, endTime, service, level, traceId);
    }

    /**
     * 统计符合条件的日志总数
     */
    long countLogs(long startTime, long endTime, String service, String level, String traceId);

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