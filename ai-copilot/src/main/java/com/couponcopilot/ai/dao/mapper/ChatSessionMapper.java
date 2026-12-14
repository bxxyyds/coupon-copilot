package com.couponcopilot.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.couponcopilot.ai.dao.entity.ChatSessionDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * AI 对话会话 Mapper。
 */
@Mapper
public interface ChatSessionMapper extends BaseMapper<ChatSessionDO> {

    @Update("UPDATE t_chat_session SET update_time = NOW() WHERE id = #{id}")
    int touchUpdateTime(@Param("id") String id);
}
