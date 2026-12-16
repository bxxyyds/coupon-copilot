package com.couponcopilot.core.service;

import com.couponcopilot.core.dto.req.CouponRedeemReq;
import com.couponcopilot.core.dto.req.CouponSearchReq;
import com.couponcopilot.core.dto.req.UserCouponPageReq;
import com.couponcopilot.core.dto.resp.CouponRedeemResp;
import com.couponcopilot.core.dto.resp.CouponTemplateResp;
import com.couponcopilot.core.dto.resp.PageResp;
import com.couponcopilot.core.dto.resp.UserCouponResp;

/**
 * C 端查券、搜券、领券与我的卡包服务接口。
 */
public interface CouponCustomerService {

    /**
     * 按分片键 shopId + templateId 查询优惠券模板详情。
     */
    CouponTemplateResp getTemplateDetail(Long shopId, Long templateId);

    /**
     * C 端搜索生效中的优惠券。
     */
    PageResp<CouponTemplateResp> searchCoupons(CouponSearchReq req);

    /**
     * C 端领取优惠券。
     */
    CouponRedeemResp redeemCoupon(CouponRedeemReq req);

    /**
     * C 端分页查询我的卡包。
     */
    PageResp<UserCouponResp> pageUserCoupons(UserCouponPageReq req);
}
