package com.couponcopilot.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.couponcopilot.ai.dao.entity.ChatMessageDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * AI 对话历史消息 Mapper。
 */
@Mapper
public interface ChatMessageMapper extends BaseMapper<ChatMessageDO> {

    /**
     * 查询指定会话最近 limit 条 user/assistant 消息（按 id 降序，由服务层反转为时间正序）。
     */
    @Select("SELECT id, session_id, role, content, citations_json, tool_calls_json, create_time "
            + "FROM t_chat_message "
            + "WHERE session_id = #{sessionId} AND role IN ('user', 'assistant') "
            + "ORDER BY id DESC LIMIT #{limit}")
    List<ChatMessageDO> selectRecentDialogMessages(@Param("sessionId") String sessionId,
                                                   @Param("limit") int limit);

    /**
     * 查询指定会话的全部展示消息（按时间正序）。
     */
    @Select("SELECT id, session_id, role, content, citations_json, tool_calls_json, create_time "
            + "FROM t_chat_message "
            + "WHERE session_id = #{sessionId} AND role IN ('user', 'assistant') "
            + "ORDER BY id ASC LIMIT #{limit}")
    List<ChatMessageDO> selectMessagesAsc(@Param("sessionId") String sessionId,
                                          @Param("limit") int limit);
}
