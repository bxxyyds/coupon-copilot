package com.couponcopilot.core.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.couponcopilot.core.dao.entity.UserCouponDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 用户领券 Mapper。
 */
public interface UserCouponMapper extends BaseMapper<UserCouponDO> {

    @Update("""
            UPDATE t_user_coupon SET status = 3, update_time = NOW()
            WHERE user_id = #{userId} AND id = #{couponId} AND status = 0 AND valid_end_time <= NOW()
            """)
    int expireIfDue(@Param("userId") Long userId, @Param("couponId") Long couponId);

    // 限领计数丢失时按唯一索引恢复，不因券已使用或过期而重新分配序号。
    @Select("""
            SELECT COALESCE(MAX(receive_count), 0) FROM t_user_coupon
            WHERE user_id = #{userId} AND coupon_template_id = #{templateId}
            """)
    int maxReceiveCount(@Param("userId") Long userId, @Param("templateId") Long templateId);

    /**
     * CAS 锁定用户券（携带分片键 user_id，仅允许 0未使用 -> 1锁定中）。
     */
    @Update("""
            UPDATE t_user_coupon
            SET status = 1, update_time = NOW()
            WHERE user_id = #{userId}
              AND id = #{userCouponId}
              AND status = 0
            """)
    int lockCoupon(@Param("userId") Long userId, @Param("userCouponId") Long userCouponId);

    /**
     * CAS 核销用户券（携带分片键 user_id，仅允许 1锁定中 -> 2已使用）。
     */
    @Update("""
            UPDATE t_user_coupon
            SET status = 2, use_time = #{useTime}, update_time = NOW()
            WHERE user_id = #{userId}
              AND id = #{userCouponId}
              AND status = 1
            """)
    int verifyCoupon(@Param("userId") Long userId,
                     @Param("userCouponId") Long userCouponId,
                     @Param("useTime") LocalDateTime useTime);

    /**
     * CAS 回滚用户券（携带分片键 user_id，1锁定中或2已使用 -> 0未使用或3已过期，并清空核销时间）。
     */
    @Update("""
            UPDATE t_user_coupon
            SET status = #{targetStatus}, use_time = NULL, update_time = NOW()
            WHERE user_id = #{userId}
              AND id = #{userCouponId}
              AND status IN (1, 2)
            """)
    int rollbackCoupon(@Param("userId") Long userId,
                       @Param("userCouponId") Long userCouponId,
                       @Param("targetStatus") Integer targetStatus);
}
