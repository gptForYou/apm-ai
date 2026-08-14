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
     * 统计符合条件的日志总数
     */
    long countLogs(long startTime, long endTime, String service, String level, String traceId);

    /**
     * 初始化存储（建表等）
     */
    void init();
}