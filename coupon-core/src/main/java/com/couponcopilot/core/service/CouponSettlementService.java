package com.couponcopilot.core.service;

import com.couponcopilot.core.dto.req.CouponCalculateReq;
import com.couponcopilot.core.dto.resp.CouponCalculateResp;

/**
 * C 端优惠券结算试算服务接口。
 */
public interface CouponSettlementService {

    /**
     * 购物车最优优惠试算。
     */
    CouponCalculateResp calculateBestCoupon(CouponCalculateReq req);
}
