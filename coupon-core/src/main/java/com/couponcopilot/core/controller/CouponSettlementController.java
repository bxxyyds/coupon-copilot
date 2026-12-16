package com.couponcopilot.core.controller;

import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.idempotent.NoDuplicateSubmit;

import com.couponcopilot.common.result.Result;
import com.couponcopilot.core.dto.req.CouponCalculateReq;
import com.couponcopilot.core.dto.req.CouponLockReq;
import com.couponcopilot.core.dto.req.CouponSettlementOrderReq;
import com.couponcopilot.core.dto.resp.CouponCalculateResp;
import com.couponcopilot.core.dto.resp.CouponSettlementResp;
import com.couponcopilot.core.service.CouponSettlementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * C 端结算试算与核销控制器。
 */
@Tag(name = "C端结算试算与核销")
@RestController
@RequestMapping("/api/coupon/settlement")
@RequiredArgsConstructor
public class CouponSettlementController {

    private final CouponSettlementService couponSettlementService;

    @Operation(summary = "购物车最优优惠试算", description = "读取当前买家有效卡包券，区分可用/不可用并按实际优惠额降序推荐最优券")
    @PostMapping("/calculate")
    public Result<CouponCalculateResp> calculate(@Valid @RequestBody CouponCalculateReq req) {
        return Result.success(couponSettlementService.calculateBestCoupon(req));
    }

    @Operation(summary = "下单锁定优惠券", description = "校验券资格并服务端重算金额，将用户券置为锁定中并创建结算单")
    @NoDuplicateSubmit(UserRole.CUSTOMER)
    @PostMapping("/lock")
    public Result<CouponSettlementResp> lock(@Valid @RequestBody CouponLockReq req) {
        return Result.success(couponSettlementService.lockCoupon(req));
    }

    @Operation(summary = "模拟支付核销优惠券", description = "将锁定中的结算单置为已核销、用户券置为已使用并记录核销时间")
    @NoDuplicateSubmit(UserRole.CUSTOMER)
    @PostMapping("/verify")
    public Result<CouponSettlementResp> verify(@Valid @RequestBody CouponSettlementOrderReq req) {
        return Result.success(couponSettlementService.verifyCoupon(req));
    }

    @Operation(summary = "模拟取消/退款回滚优惠券", description = "将结算单置为已退款；未过期用户券恢复为未使用，已过期用户券置为已过期")
    @NoDuplicateSubmit(UserRole.CUSTOMER)
    @PostMapping("/refund")
    public Result<CouponSettlementResp> refund(@Valid @RequestBody CouponSettlementOrderReq req) {
        return Result.success(couponSettlementService.refundCoupon(req));
    }
}
