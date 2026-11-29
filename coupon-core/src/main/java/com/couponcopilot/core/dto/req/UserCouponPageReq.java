package com.couponcopilot.core.dto.req;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/**
 * C 端我的卡包分页查询请求。
 */
@Data
@Schema(description = "C 端我的卡包分页查询请求")
public class UserCouponPageReq {

    @Min(value = 1, message = "页码 current 必须大于等于 1")
    @Schema(description = "当前页码", example = "1", defaultValue = "1")
    private Long current = 1L;

    @Min(value = 1, message = "每页条数 size 必须在 1~100 之间")
    @Max(value = 100, message = "每页条数 size 必须在 1~100 之间")
    @Schema(description = "每页条数（最大100）", example = "10", defaultValue = "10")
    private Long size = 10L;

    @Min(value = 0, message = "优惠券状态非法")
    @Max(value = 4, message = "优惠券状态非法")
    @Schema(description = "状态筛选：0未使用 1锁定中 2已使用 3已过期 4已撤回")
    private Integer status;
}
