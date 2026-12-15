package com.couponcopilot.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.couponcopilot.ai.dao.entity.AiTraceLogDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * AI 全链路 Trace Mapper。
 */
@Mapper
public interface AiTraceLogMapper extends BaseMapper<AiTraceLogDO> {
}
