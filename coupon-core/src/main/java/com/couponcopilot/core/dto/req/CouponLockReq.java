package com.couponcopilot.core.dto.req;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * C 端下单锁定优惠券请求。
 */
@Data
@Schema(description = "C 端下单锁定优惠券请求")
public class CouponLockReq {

    @NotBlank(message = "业务订单号不能为空")
    @Size(max = 64, message = "业务订单号长度不能超过64")
    @Schema(description = "业务订单号（防重唯一键）", example = "ORD-20261129-0001")
    private String orderId;

    @NotNull(message = "用户优惠券ID不能为空")
    @Schema(description = "要锁定的用户卡包券ID", example = "2126985884169482241")
    private Long userCouponId;

    @NotNull(message = "订单所属店铺ID shopId 不能为空")
    @Min(value = 0, message = "店铺ID不能为负数")
    @Schema(description = "订单所属店铺ID（必填，服务端据此校验优惠券店铺归属，防止跨店用券）", example = "1001")
    private Long shopId;

    @NotEmpty(message = "购物车商品清单不能为空")
    @Valid
    @Schema(description = "订单商品清单（服务端按此重算优惠与实付金额）")
    private List<CartItemReq> items;
}
