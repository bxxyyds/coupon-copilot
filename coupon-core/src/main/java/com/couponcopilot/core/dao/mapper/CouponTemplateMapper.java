package com.couponcopilot.core.dao.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.couponcopilot.core.dao.entity.CouponTemplateDO;
import com.couponcopilot.core.dao.entity.UserCouponDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 优惠券模板 Mapper。
 */
public interface CouponTemplateMapper extends BaseMapper<CouponTemplateDO> {

    @Update("""
            UPDATE t_coupon_template SET status = 1, update_time = NOW()
            WHERE shop_id = #{shopId} AND id = #{templateId} AND del_flag = 0
              AND status = 0 AND valid_end_time <= NOW()
            """)
    int closeIfDue(@Param("shopId") Long shopId, @Param("templateId") Long templateId);

    // 只加载当前店铺的 ID，包含已下线和已过期的模板，保持详情查询原有语义。
    @Select("""
            SELECT id FROM t_coupon_template
            WHERE shop_id = #{shopId} AND id > #{afterId} AND del_flag = 0
            ORDER BY id LIMIT #{pageSize}
            """)
    List<Long> selectTemplateIds(@Param("shopId") Long shopId, @Param("afterId") long afterId,
                                 @Param("pageSize") int pageSize);

    /**
     * 按分片键 shop_id 分组批量回查模板，避免无分片键的跨分片 IN 查询。
     */
    static Map<Long, CouponTemplateDO> selectMapByShopGroup(CouponTemplateMapper mapper,
                                                            Collection<UserCouponDO> userCoupons) {
        if (userCoupons == null || userCoupons.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, Set<Long>> shopToTemplateIds = userCoupons.stream()
                .collect(Collectors.groupingBy(
                        UserCouponDO::getShopId,
                        Collectors.mapping(UserCouponDO::getCouponTemplateId, Collectors.toSet())
                ));
        Map<Long, CouponTemplateDO> result = new HashMap<>();
        for (Map.Entry<Long, Set<Long>> entry : shopToTemplateIds.entrySet()) {
            List<CouponTemplateDO> templates = mapper.selectList(Wrappers.lambdaQuery(CouponTemplateDO.class)
                    .eq(CouponTemplateDO::getShopId, entry.getKey())
                    .in(CouponTemplateDO::getId, entry.getValue()));
            for (CouponTemplateDO tpl : templates) {
                result.put(tpl.getId(), tpl);
            }
        }
        return result;
    }

    /**
     * 原子增发模板库存（携带分片键 shop_id，仅允许对生效中模板操作）。
     */
    @Update("""
            UPDATE t_coupon_template
            SET stock = stock + #{delta}, update_time = NOW()
            WHERE shop_id = #{shopId}
              AND id = #{templateId}
              AND status = 0
              AND del_flag = 0
            """)
    int increaseStock(@Param("shopId") Long shopId,
                      @Param("templateId") Long templateId,
                      @Param("delta") Integer delta);

    /**
     * 紧急下线模板（携带分片键 shop_id，将状态置为已结束）。
     */
    @Update("""
            UPDATE t_coupon_template
            SET status = 1, update_time = NOW()
            WHERE shop_id = #{shopId}
              AND id = #{templateId}
              AND status = 0
              AND del_flag = 0
            """)
    int terminateTemplate(@Param("shopId") Long shopId,
                          @Param("templateId") Long templateId);

    /**
     * 原子扣减 1 张模板库存（携带分片键 shop_id，已预扣的请求即使随后下线也应履约）。
     */
    @Update("""
            UPDATE t_coupon_template
            SET stock = stock - 1, update_time = NOW()
            WHERE shop_id = #{shopId}
              AND id = #{templateId}
              AND del_flag = 0
              AND stock > 0
            """)
    int decrementStock(@Param("shopId") Long shopId,
                       @Param("templateId") Long templateId);
}
