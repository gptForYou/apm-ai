package com.apm.server.storage.spi;

import com.apm.common.model.SpanDTO;
import com.apm.common.model.TraceDTO;

import java.util.List;

/**
 * Trace 存储 SPI —— 各存储实现需实现此接口
 */
public interface TraceStorage {

    /**
     * 保存一批 Span
     */
    void saveSpans(String serviceName, String serviceInstance, List<SpanDTO> spans);

    /**
     * 按条件查询 Trace 列表
     */
    List<TraceDTO> queryTraces(String serviceName, long startTime, long endTime, int limit, int offset);

    /**
     * 按 traceId 查询完整链路
     */
    TraceDTO getTrace(String traceId);

    /**
     * 按条件查询 Trace 列表（支持 service 和 traceId 模糊搜索）
     */
    List<TraceDTO> queryTraces(String serviceName, long startTime, long endTime, int limit, int offset, String traceIdFilter);

    /**
     * 查询所有服务的 Trace 列表（不限 service）
     */
    List<TraceDTO> queryAllTraces(long startTime, long endTime, int limit, int offset, String traceIdFilter);

    /**
     * 高级查询：支持 Trace 列表筛选（service / traceId 模糊 / endpoint 模糊 / 状态 / 耗时范围）与排序
     *
     * @param serviceName    服务名，为空或 null 表示所有服务
     * @param startTime      起始时间
     * @param endTime        结束时间
     * @param limit          条数限制
     * @param offset         偏移量
     * @param traceIdFilter  traceId 模糊搜索，可为 null
     * @param endpointFilter endpoint（operation_name）模糊搜索，可为 null
     * @param errorFilter    状态过滤，null 表示全部；true 仅错误；false 仅正常
     * @param minDuration    最小耗时（毫秒），&lt;=0 表示不限制
     * @param maxDuration    最大耗时（毫秒），&lt;=0 表示不限制
     * @param sortField      排序字段：startTime | duration
     * @param sortOrder      排序方向：asc | desc
     */
    List<TraceDTO> queryTraces(String serviceName, long startTime, long endTime, int limit, int offset,
                               String traceIdFilter, String endpointFilter, Boolean errorFilter,
                               long minDuration, long maxDuration,
                               String sortField, String sortOrder);

    /**
     * 查询所有服务的 Trace 列表（不限 service，支持状态/耗时过滤与排序）
     */
    List<TraceDTO> queryAllTraces(long startTime, long endTime, int limit, int offset, String traceIdFilter,
                                  String endpointFilter, Boolean errorFilter,
                                  long minDuration, long maxDuration,
                                  String sortField, String sortOrder);

    /**
     * 统计符合条件的 Trace 总数
     */
    long countTraces(String serviceName, long startTime, long endTime,
                     String traceIdFilter, String endpointFilter, Boolean errorFilter,
                     long minDuration, long maxDuration);

    /**
     * 初始化存储（建表等）
     */
    void init();

    /**
     * 查询指定时间窗口内的 EXIT span（用于拓扑推导）
     */
    List<SpanDTO> queryExitSpans(long startTime);

    /**
     * 查询指定时间窗口内的 DATABASE 层 span（用于 SQL 语句监控聚合）
     */
    List<SpanDTO> queryDatabaseSpans(long startTime, long endTime, String serviceName, int limit);

    /**
     * 查询指定时间窗口内出现过的真实服务名（从 ENTRY span 识别）
     */
    List<String> queryServiceNames(long startTime);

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
