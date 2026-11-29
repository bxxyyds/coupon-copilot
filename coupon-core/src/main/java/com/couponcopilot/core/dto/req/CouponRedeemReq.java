package com.couponcopilot.core.dto.req;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * C 端领取优惠券请求。
 */
@Data
@Schema(description = "C 端领取优惠券请求")
public class CouponRedeemReq {

    @NotNull(message = "店铺ID不能为空")
    @Min(value = 0, message = "店铺ID不能为负数")
    @Schema(description = "店铺ID（平台券传0）", example = "1001")
    private Long shopId;

    @NotNull(message = "优惠券模板ID不能为空")
    @Schema(description = "优惠券模板ID", example = "2126248512843792385")
    private Long templateId;
}
