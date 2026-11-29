package com.couponcopilot.core.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.couponcopilot.core.dao.entity.CouponSettlementDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 优惠券结算单 Mapper。
 */
public interface CouponSettlementMapper extends BaseMapper<CouponSettlementDO> {

    /**
     * CAS 核销结算单（仅允许从 0 锁定中迁移到 1 已核销）。
     */
    @Update("""
            UPDATE t_coupon_settlement
            SET status = 1, update_time = NOW()
            WHERE id = #{id}
              AND user_id = #{userId}
              AND status = 0
            """)
    int verifySettlement(@Param("id") Long id, @Param("userId") Long userId);

    /**
     * CAS 退款结算单（允许从 0 锁定中或 1 已核销迁移到 2 已退款）。
     */
    @Update("""
            UPDATE t_coupon_settlement
            SET status = 2, update_time = NOW()
            WHERE id = #{id}
              AND user_id = #{userId}
              AND status IN (0, 1)
            """)
    int refundSettlement(@Param("id") Long id, @Param("userId") Long userId);
}
