package com.couponcopilot.core.dto.resp;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

/**
 * 购物车最优优惠试算响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "购物车最优优惠试算响应")
public class CouponCalculateResp {

    @Schema(description = "购物车商品原价总额")
    private BigDecimal originalAmount;

    @Schema(description = "最优推荐优惠券（无可用券时为 null）")
    private CouponCalculateItemResp bestCoupon;

    @Schema(description = "可用券列表（按优惠金额降序）")
    private List<CouponCalculateItemResp> available;

    @Schema(description = "不可用券列表（附原因与凑单差额）")
    private List<CouponCalculateItemResp> unavailable;
}
