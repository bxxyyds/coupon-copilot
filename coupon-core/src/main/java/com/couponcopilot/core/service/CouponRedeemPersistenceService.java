package com.couponcopilot.core.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.common.enums.UserCouponSourceEnum;
import com.couponcopilot.core.common.enums.UserCouponStatusEnum;
import com.couponcopilot.core.dao.entity.UserCouponDO;
import com.couponcopilot.core.dao.mapper.CouponTemplateMapper;
import com.couponcopilot.core.dao.mapper.UserCouponMapper;
import com.couponcopilot.core.mq.model.CouponRedeemEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class CouponRedeemPersistenceService {
    private final CouponTemplateMapper templates;
    private final UserCouponMapper coupons;
    private final TransactionTemplate transaction;

    public void save(CouponRedeemEvent event) {
        UserCouponDO coupon = UserCouponDO.builder()
                .id(event.msgId()).userId(event.userId()).shopId(event.shopId())
                .couponTemplateId(event.templateId()).receiveCount(event.receiveCount())
                .receiveTime(event.receiveTime()).validStartTime(event.validStartTime())
                .validEndTime(event.validEndTime()).source(UserCouponSourceEnum.ACTIVE_REDEEM.getCode())
                .status(UserCouponStatusEnum.UNUSED.getCode()).build();
        try {
            transaction.executeWithoutResult(status -> {
                // 先插券，重投时即使库存已归零也能识别主键冲突。
                if (coupons.insert(coupon) != 1) {
                    throw new ServiceException("领券记录保存失败");
                }
                if (templates.decrementStock(event.shopId(), event.templateId()) != 1) {
                    throw new ServiceException("模板扣库存失败");
                }
            });
        } catch (DuplicateKeyException ex) {
            // 事务回滚后核实是否真是同一条消息，其他唯一键冲突不能当作成功。
            if (!coupons.exists(Wrappers.lambdaQuery(UserCouponDO.class)
                    .eq(UserCouponDO::getUserId, event.userId())
                    .eq(UserCouponDO::getId, event.msgId())
                    .eq(UserCouponDO::getShopId, event.shopId())
                    .eq(UserCouponDO::getCouponTemplateId, event.templateId())
                    .eq(UserCouponDO::getReceiveCount, event.receiveCount()))) {
                throw ex;
            }
        }
    }
}
