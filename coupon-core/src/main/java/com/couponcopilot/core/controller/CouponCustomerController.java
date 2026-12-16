package com.couponcopilot.core.controller;

import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.idempotent.NoDuplicateSubmit;
import com.couponcopilot.common.result.Result;
import com.couponcopilot.core.dto.req.CouponRedeemReq;
import com.couponcopilot.core.dto.req.CouponSearchReq;
import com.couponcopilot.core.dto.req.UserCouponPageReq;
import com.couponcopilot.core.dto.resp.CouponRedeemResp;
import com.couponcopilot.core.dto.resp.CouponTemplateResp;
import com.couponcopilot.core.dto.resp.PageResp;
import com.couponcopilot.core.dto.resp.UserCouponResp;
import com.couponcopilot.core.service.CouponCustomerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * C 端查券、搜券、领券与我的卡包控制器。
 */
@Tag(name = "C端查券、领券与卡包")
@RestController
@RequestMapping("/api/coupon")
@RequiredArgsConstructor
public class CouponCustomerController {

    private final CouponCustomerService couponCustomerService;

    @Operation(summary = "查询优惠券详情", description = "强制携带分片键 shopId 查询优惠券模板详情")
    @GetMapping("/template/{shopId}/{templateId}")
    public Result<CouponTemplateResp> detail(@PathVariable Long shopId, @PathVariable Long templateId) {
        return Result.success(couponCustomerService.getTemplateDetail(shopId, templateId));
    }

    @Operation(summary = "搜索优惠券", description = "搜索生效中且未过期的优惠券（v0.1 基于 MySQL LIKE）")
    @GetMapping("/search")
    public Result<PageResp<CouponTemplateResp>> search(@Valid @ParameterObject CouponSearchReq req) {
        return Result.success(couponCustomerService.searchCoupons(req));
    }

    @Operation(summary = "领取优惠券", description = "返回受理回执，实际到账以卡包为准。需要请求头 X-Role: CUSTOMER 与 X-User-Id")
    @NoDuplicateSubmit(UserRole.CUSTOMER)
    @PostMapping("/redeem")
    public Result<CouponRedeemResp> redeem(@Valid @RequestBody CouponRedeemReq req) {
        return Result.success(couponCustomerService.redeemCoupon(req));
    }

    @Operation(summary = "查询我的卡包", description = "按当前买家 userId 分页查询已领取的优惠券列表，需要请求头 X-Role: CUSTOMER 与 X-User-Id")
    @GetMapping("/user-coupons")
    public Result<PageResp<UserCouponResp>> userCoupons(@Valid @ParameterObject UserCouponPageReq req) {
        return Result.success(couponCustomerService.pageUserCoupons(req));
    }
}
