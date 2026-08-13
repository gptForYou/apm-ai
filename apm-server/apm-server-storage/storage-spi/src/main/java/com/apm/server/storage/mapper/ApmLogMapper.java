package com.apm.server.storage.mapper;

import com.apm.server.storage.entity.ApmLogEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * apm_log 表 Mapper —— MyBatis Plus ORM 数据访问
 */
@Mapper
public interface ApmLogMapper extends BaseMapper<ApmLogEntity> {

    /**
     * 批量插入日志（SQL 见 mapper/ApmLogMapper.xml）
     */
    int batchInsertLogs(@Param("list") List<ApmLogEntity> list);
}