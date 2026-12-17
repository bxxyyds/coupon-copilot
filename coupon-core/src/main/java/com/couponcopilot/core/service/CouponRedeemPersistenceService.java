package com.couponcopilot.core.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.common.enums.UserCouponSourceEnum;
import com.couponcopilot.core.common.enums.UserCouponStatusEnum;
import com.couponcopilot.core.dao.entity.CouponDelayTaskDO;
import com.couponcopilot.core.dao.entity.UserCouponDO;
import com.couponcopilot.core.dao.mapper.CouponDelayTaskMapper;
import com.couponcopilot.core.dao.mapper.CouponTemplateMapper;
import com.couponcopilot.core.dao.mapper.UserCouponMapper;
import com.couponcopilot.core.mq.model.CouponRedeemEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class CouponRedeemPersistenceService {
    private final CouponTemplateMapper templates;
    private final UserCouponMapper coupons;
    private final TransactionTemplate transaction;
    private final CouponDelayTaskMapper delayTasks;

    public void save(CouponRedeemEvent event) {
        // 默认 REQUIRED 会加入已有事务，导致 save 返回时尚未真正提交。
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new ServiceException("领券落库必须独立开启短事务");
        }
        UserCouponDO coupon = toCoupon(event);
        try {
            transaction.executeWithoutResult(status -> insertAndDeduct(coupon));
        } catch (DuplicateKeyException conflict) {
            // 让异常先退出事务并完成回滚，再确认是否为同一消息的重投。
            if (!alreadyPersisted(event)) {
                throw conflict;
            }
        }
    }

    private void insertAndDeduct(UserCouponDO coupon) {
        // 先插券，库存已归零时仍能识别重复消息。三次写入必须一起提交。
        if (coupons.insert(coupon) != 1) {
            throw new ServiceException("领券记录保存失败");
        }
        if (templates.decrementStock(coupon.getShopId(), coupon.getCouponTemplateId()) != 1) {
            throw new ServiceException("模板扣库存失败");
        }
        delayTasks.insert(CouponDelayTaskDO.user(coupon.getId(), coupon.getUserId(), coupon.getValidEndTime()));
    }

    private boolean alreadyPersisted(CouponRedeemEvent event) {
        // 联合唯一键相同但消息 ID 不同属于业务冲突，不能静默确认消费。
        return coupons.exists(Wrappers.lambdaQuery(UserCouponDO.class)
                .eq(UserCouponDO::getUserId, event.userId())
                .eq(UserCouponDO::getId, event.msgId())
                .eq(UserCouponDO::getShopId, event.shopId())
                .eq(UserCouponDO::getCouponTemplateId, event.templateId())
                .eq(UserCouponDO::getReceiveCount, event.receiveCount()));
    }

    private UserCouponDO toCoupon(CouponRedeemEvent event) {
        return UserCouponDO.builder()
                .id(event.msgId()).userId(event.userId()).shopId(event.shopId())
                .couponTemplateId(event.templateId()).receiveCount(event.receiveCount())
                .receiveTime(event.receiveTime()).validStartTime(event.validStartTime())
                .validEndTime(event.validEndTime()).source(UserCouponSourceEnum.ACTIVE_REDEEM.getCode())
                .status(UserCouponStatusEnum.UNUSED.getCode()).build();
    }
}
