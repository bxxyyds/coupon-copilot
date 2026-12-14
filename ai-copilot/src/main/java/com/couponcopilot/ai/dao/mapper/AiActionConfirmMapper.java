package com.couponcopilot.ai.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.couponcopilot.ai.dao.entity.AiActionConfirmDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 人工确认状态机 Mapper：提供原子 CAS 状态迁移 SQL，防止并发重复执行。
 */
@Mapper
public interface AiActionConfirmMapper extends BaseMapper<AiActionConfirmDO> {

    /**
     * CAS 抢占执行权：仅 PENDING 且未过期记录允许流转为 EXECUTING。
     */
    @Update("UPDATE t_ai_action_confirm SET status = 'EXECUTING', update_time = NOW() "
            + "WHERE id = #{id} AND status = 'PENDING' AND expire_time > #{now}")
    int casMarkExecuting(@Param("id") Long id, @Param("now") LocalDateTime now);

    /**
     * CAS 标记过期：将超时未确认的 PENDING 记录流转为 EXPIRED。
     */
    @Update("UPDATE t_ai_action_confirm SET status = 'EXPIRED', update_time = NOW() "
            + "WHERE id = #{id} AND status = 'PENDING' AND expire_time <= #{now}")
    int casMarkExpired(@Param("id") Long id, @Param("now") LocalDateTime now);

    /**
     * CAS 标记拒绝：仅 PENDING 记录允许用户主动取消。
     */
    @Update("UPDATE t_ai_action_confirm SET status = 'REJECTED', update_time = NOW() "
            + "WHERE id = #{id} AND status = 'PENDING'")
    int casMarkRejected(@Param("id") Long id);

    /**
     * 执行结束后回写最终状态（EXECUTED / FAILED）与执行结果 JSON。
     */
    @Update("UPDATE t_ai_action_confirm SET status = #{status}, result_json = #{resultJson}, update_time = NOW() "
            + "WHERE id = #{id} AND status = 'EXECUTING'")
    int markFinished(@Param("id") Long id,
                     @Param("status") String status,
                     @Param("resultJson") String resultJson);
}
