package com.couponcopilot.core.controller;

import com.couponcopilot.common.result.Result;
import com.couponcopilot.core.dto.req.CouponCalculateReq;
import com.couponcopilot.core.dto.resp.CouponCalculateResp;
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
}
