package com.couponcopilot.core.service;

import com.couponcopilot.core.dto.req.CouponCalculateReq;
import com.couponcopilot.core.dto.req.CouponLockReq;
import com.couponcopilot.core.dto.req.CouponSettlementOrderReq;
import com.couponcopilot.core.dto.resp.CouponCalculateResp;
import com.couponcopilot.core.dto.resp.CouponSettlementResp;

/**
 * C 端优惠券结算试算、锁定、核销与退款服务接口。
 */
public interface CouponSettlementService {

    /**
     * 购物车最优优惠试算。
     */
    CouponCalculateResp calculateBestCoupon(CouponCalculateReq req);

    /**
     * 下单锁定优惠券。
     */
    CouponSettlementResp lockCoupon(CouponLockReq req);

    /**
     * 模拟支付核销优惠券。
     */
    CouponSettlementResp verifyCoupon(CouponSettlementOrderReq req);

    /**
     * 模拟取消订单/退款回滚优惠券。
     */
    CouponSettlementResp refundCoupon(CouponSettlementOrderReq req);
}
