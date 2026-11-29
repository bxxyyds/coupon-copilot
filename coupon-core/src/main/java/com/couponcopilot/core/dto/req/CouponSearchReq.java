package com.couponcopilot.core.dto.req;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/**
 * C 端搜索优惠券请求。
 */
@Data
@Schema(description = "C 端搜索优惠券请求")
public class CouponSearchReq {

    @Min(value = 1, message = "页码 current 必须大于等于 1")
    @Schema(description = "当前页码", example = "1", defaultValue = "1")
    private Long current = 1L;

    @Min(value = 1, message = "每页条数 size 必须在 1~100 之间")
    @Max(value = 100, message = "每页条数 size 必须在 1~100 之间")
    @Schema(description = "每页条数（最大100）", example = "10", defaultValue = "10")
    private Long size = 10L;

    @Schema(description = "优惠券名称关键词", example = "满200")
    private String keyword;

    @Schema(description = "指定商品编码精确筛选")
    private String goodsCode;

    @Min(value = 0, message = "券类型筛选非法")
    @Max(value = 2, message = "券类型筛选非法")
    @Schema(description = "券类型：0立减 1满减 2折扣")
    private Integer type;

    @Min(value = 0, message = "适用对象筛选非法")
    @Max(value = 1, message = "适用对象筛选非法")
    @Schema(description = "适用对象：0指定商品 1全店通用")
    private Integer target;

    @Min(value = 0, message = "店铺ID不能为负数")
    @Schema(description = "可选店铺ID筛选（0代表平台券）")
    private Long shopId;
}
