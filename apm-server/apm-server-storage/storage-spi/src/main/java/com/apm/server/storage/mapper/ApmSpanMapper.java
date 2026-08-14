package com.apm.server.storage.mapper;

import com.apm.server.storage.entity.ApmSpanEntity;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * apm_span 表 Mapper —— MyBatis Plus ORM 数据访问
 */
@Mapper
public interface ApmSpanMapper extends BaseMapper<ApmSpanEntity> {

    /**
     * 批量插入 Span（SQL 见 mapper/ApmSpanMapper.xml）
     */
    int batchInsertSpans(@Param("list") List<ApmSpanEntity> list);

    /**
     * Trace 列表聚合分页查询（SQL 见 mapper/ApmSpanMapper.xml）
     */
    List<Map<String, Object>> queryTracePage(@Param("serviceName") String serviceName,
                                  @Param("startTime") long startTime,
                                  @Param("endTime") long endTime,
                                  @Param("traceIdFilter") String traceIdFilter,
                                  @Param("endpointFilter") String endpointFilter,
                                  @Param("errorFilter") Integer errorFilter,
                                  @Param("minDuration") long minDuration,
                                  @Param("maxDuration") long maxDuration,
                                  @Param("sortField") String sortField,
                                  @Param("sortOrder") String sortOrder,
                                  @Param("offset") int offset,
                                  @Param("limit") int limit);

    /**
     * Trace 总数统计（SQL 见 mapper/ApmSpanMapper.xml）
     */
    long countTracePage(@Param("serviceName") String serviceName,
                        @Param("startTime") long startTime,
                        @Param("endTime") long endTime,
                        @Param("traceIdFilter") String traceIdFilter,
                        @Param("endpointFilter") String endpointFilter,
                        @Param("errorFilter") Integer errorFilter,
                        @Param("minDuration") long minDuration,
                        @Param("maxDuration") long maxDuration);

    /**
     * 查询最近时间窗口内的 EXIT span（用于拓扑推导），忽略分页插件（SQL 见 mapper/ApmSpanMapper.xml）
     */
    @InterceptorIgnore(tenantLine = "true")
    List<ApmSpanEntity> queryExitSpans(@Param("startTime") long startTime);

    /**
     * 查询时间窗口内的 DATABASE 层 span（用于 SQL 语句监控聚合），忽略分页插件（SQL 见 mapper/ApmSpanMapper.xml）
     */
    @InterceptorIgnore(tenantLine = "true")
    List<ApmSpanEntity> queryDatabaseSpans(@Param("startTime") long startTime,
                                           @Param("endTime") long endTime,
                                           @Param("serviceName") String serviceName,
                                           @Param("limit") int limit);

    /**
     * 查询时间窗口内出现过的真实服务名（从 ENTRY span 识别）（SQL 见 mapper/ApmSpanMapper.xml）
     */
    List<String> queryServiceNames(@Param("startTime") long startTime);
}