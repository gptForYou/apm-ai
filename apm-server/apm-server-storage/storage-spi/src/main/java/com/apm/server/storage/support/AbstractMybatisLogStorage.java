package com.apm.server.storage.support;

import com.apm.common.model.LogDTO;
import com.apm.server.storage.entity.ApmLogEntity;
import com.apm.server.storage.mapper.ApmLogMapper;
import com.apm.server.storage.spi.LogStorage;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;

/**
 * 基于 MyBatis Plus 的日志存储抽象实现。
 * 数据访问全部通过 ApmLogMapper 完成，子类仅需提供建表 DDL。
 */
public abstract class AbstractMybatisLogStorage implements LogStorage {

    protected final ApmLogMapper logMapper;
    protected final JdbcTemplate jdbc;

    public AbstractMybatisLogStorage(ApmLogMapper logMapper, JdbcTemplate jdbc) {
        this.logMapper = logMapper;
        this.jdbc = jdbc;
    }

    @Override
    public void saveLogs(List<LogDTO> logs) {
        if (logs == null || logs.isEmpty()) {
            return;
        }
        List<ApmLogEntity> entities = new ArrayList<>();
        for (LogDTO log : logs) {
            ApmLogEntity e = new ApmLogEntity();
            e.setServiceName(log.getServiceName());
            e.setServiceInstance(log.getServiceInstance());
            e.setTraceId(log.getTraceId());
            e.setSpanId(log.getSpanId());
            e.setLogTime(log.getTimestamp());
            e.setLogLevel(log.getLevel());
            e.setThreadName(log.getThread());
            e.setLoggerName(log.getLogger());
            e.setMessage(log.getMessage());
            e.setStackTrace(log.getStackTrace());
            entities.add(e);
        }
        logMapper.batchInsertLogs(entities);
    }

    @Override
    public List<LogDTO> queryLogs(long startTime, long endTime, String service, String level, String traceId, int limit, int offset) {
        LambdaQueryWrapper<ApmLogEntity> wrapper = buildWrapper(startTime, endTime, service, level, traceId);
        wrapper.orderByDesc(ApmLogEntity::getLogTime);
        Page<ApmLogEntity> page = new Page<>(offset / Math.max(limit, 1) + 1, Math.max(limit, 1));
        IPage<ApmLogEntity> result = logMapper.selectPage(page, wrapper);
        return toLogDTOs(result.getRecords());
    }

    @Override
    public long countLogs(long startTime, long endTime, String service, String level, String traceId) {
        LambdaQueryWrapper<ApmLogEntity> wrapper = buildWrapper(startTime, endTime, service, level, traceId);
        return logMapper.selectCount(wrapper);
    }

    @Override
    public void deleteBefore(long cutoffTime) {
        int deleted = jdbc.update("DELETE FROM apm_log WHERE log_time < ?", cutoffTime);
        if (deleted > 0) {
            org.slf4j.LoggerFactory.getLogger(AbstractMybatisLogStorage.class)
                    .info("[Storage] TTL log cleanup done, deleted {} rows before={}", deleted, cutoffTime);
        }
    }

    private LambdaQueryWrapper<ApmLogEntity> buildWrapper(long startTime, long endTime, String service, String level, String traceId) {
        LambdaQueryWrapper<ApmLogEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.ge(ApmLogEntity::getLogTime, startTime)
                .le(ApmLogEntity::getLogTime, endTime);
        if (service != null && !service.trim().isEmpty()) {
            wrapper.eq(ApmLogEntity::getServiceName, service.trim());
        }
        if (level != null && !level.trim().isEmpty()) {
            wrapper.eq(ApmLogEntity::getLogLevel, level.trim().toUpperCase());
        }
        if (traceId != null && !traceId.trim().isEmpty()) {
            wrapper.like(ApmLogEntity::getTraceId, traceId.trim());
        }
        return wrapper;
    }

    private List<LogDTO> toLogDTOs(List<ApmLogEntity> entities) {
        List<LogDTO> result = new ArrayList<>();
        for (ApmLogEntity e : entities) {
            LogDTO dto = new LogDTO();
            dto.setId(e.getId());
            dto.setServiceName(e.getServiceName());
            dto.setServiceInstance(e.getServiceInstance());
            dto.setTraceId(e.getTraceId());
            dto.setSpanId(e.getSpanId());
            dto.setTimestamp(e.getLogTime() == null ? 0 : e.getLogTime());
            dto.setLevel(e.getLogLevel());
            dto.setThread(e.getThreadName());
            dto.setLogger(e.getLoggerName());
            dto.setMessage(e.getMessage());
            dto.setStackTrace(e.getStackTrace());
            result.add(dto);
        }
        return result;
    }
}