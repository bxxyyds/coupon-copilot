package com.couponcopilot.core.dao.mapper;

import com.couponcopilot.core.dao.entity.CouponDelayTaskDO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

public interface CouponDelayTaskMapper {
    @Insert("""
            INSERT INTO t_coupon_delay_task (tag, business_id, shard_id, valid_end_time)
            VALUES (#{tag}, #{businessId}, #{shardId}, #{validEndTime})
            """)
    void insert(CouponDelayTaskDO task);

    @Select("""
            SELECT tag, business_id, shard_id, valid_end_time FROM t_coupon_delay_task
            WHERE (state = 'PENDING' AND valid_end_time <= #{until})
               OR (state = 'SENDING' AND next_attempt_at <= NOW())
            ORDER BY valid_end_time, tag, business_id LIMIT 100
            """)
    List<CouponDelayTaskDO> pending(@Param("until") LocalDateTime until);

    // 超时后可重新抢占，进程在发送前后退出都不会永久卡住任务。
    @Update("""
            UPDATE t_coupon_delay_task
            SET state = 'SENDING', claim_token = #{token}, next_attempt_at = DATE_ADD(NOW(), INTERVAL 60 SECOND)
            WHERE tag = #{task.tag} AND business_id = #{task.businessId}
              AND (state = 'PENDING' OR (state = 'SENDING' AND next_attempt_at <= NOW()))
            """)
    int claim(@Param("task") CouponDelayTaskDO task, @Param("token") String token);

    @Update("""
            UPDATE t_coupon_delay_task SET state = 'SENT', claim_token = NULL
            WHERE tag = #{task.tag} AND business_id = #{task.businessId}
              AND state = 'SENDING' AND claim_token = #{token}
            """)
    int sent(@Param("task") CouponDelayTaskDO task, @Param("token") String token);
}
