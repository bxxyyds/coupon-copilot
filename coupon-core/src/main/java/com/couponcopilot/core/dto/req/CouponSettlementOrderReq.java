package com.couponcopilot.core.dto.req;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 基于订单号的核销或退款请求。
 */
@Data
@Schema(description = "优惠券结算单操作请求")
public class CouponSettlementOrderReq {

    @NotBlank(message = "业务订单号不能为空")
    @Size(max = 64, message = "业务订单号长度不能超过64")
    @Schema(description = "业务订单号", example = "ORD-20261129-0001")
    private String orderId;
}
