package com.couponcopilot.core.dto.req;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

/**
 * C 端购物车最优优惠试算请求。
 */
@Data
@Schema(description = "C 端购物车最优优惠试算请求")
public class CouponCalculateReq {

    @Min(value = 0, message = "店铺ID不能为负数")
    @Schema(description = "可选结算店铺ID；传入时仅当前店铺券与平台券(0)可用，不传则跨店全卡包试算", example = "1001")
    private Long shopId;

    @NotEmpty(message = "购物车商品清单不能为空")
    @Valid
    @Schema(description = "购物车商品清单")
    private List<CartItemReq> items;
}
