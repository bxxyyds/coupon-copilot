package com.couponcopilot.core.mq.consumer;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.common.idempotent.NoMQDuplicateConsume;
import com.couponcopilot.core.cache.CouponRedeemCache;
import com.couponcopilot.core.dao.entity.CouponTemplateDO;
import com.couponcopilot.core.dao.entity.UserCouponDO;
import com.couponcopilot.core.dao.mapper.CouponTemplateMapper;
import com.couponcopilot.core.dao.mapper.UserCouponMapper;
import com.couponcopilot.core.mq.model.CouponTemplateCloseEvent;
import com.couponcopilot.core.mq.model.UserCouponExpireEvent;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class CouponDelayMessageHandler {
    private final CouponTemplateMapper templates;
    private final UserCouponMapper coupons;
    private final CouponRedeemCache cache;

    @NoMQDuplicateConsume
    public void close(String key, CouponTemplateCloseEvent event) {
        if (templates.closeIfDue(event.shopId(), event.templateId()) == 0) {
            CouponTemplateDO template = templates.selectOne(Wrappers.lambdaQuery(CouponTemplateDO.class)
                    .eq(CouponTemplateDO::getShopId, event.shopId())
                    .eq(CouponTemplateDO::getId, event.templateId()));
            if (template == null) return;
            if (template.getStatus() == 0) {
                // 提前到达时释放幂等占位，避免吞掉真正到期的消息。
                throw new ServiceException("模板尚未到期，请稍后重试");
            }
        }
        // 数据库已结束也需重试缓存同步。Lua 不会重建到期的 Hash。
        cache.terminate(event.templateId());
    }

    @NoMQDuplicateConsume
    public void expire(String key, UserCouponExpireEvent event) {
        if (coupons.expireIfDue(event.userId(), event.userCouponId()) == 0
                && coupons.exists(Wrappers.lambdaQuery(UserCouponDO.class)
                .eq(UserCouponDO::getUserId, event.userId())
                .eq(UserCouponDO::getId, event.userCouponId())
                .eq(UserCouponDO::getStatus, 0))) {
            throw new ServiceException("用户券尚未到期，请稍后重试");
        }
        // 锁定中的券由结算回滚时按有效期决定是否过期。
    }
}
