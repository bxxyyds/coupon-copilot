package com.couponcopilot.core.dto.req;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 购物车单品结算项。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "购物车单品项")
public class CartItemReq {

    @NotBlank(message = "商品编码不能为空")
    @Schema(description = "商品编码", example = "SKU-001")
    private String goodsCode;

    @NotNull(message = "商品单价不能为空")
    @DecimalMin(value = "0.01", message = "商品单价必须大于 0")
    @Digits(integer = 10, fraction = 2, message = "商品单价最多保留 2 位小数")
    @Schema(description = "商品单价（元）", example = "150.00")
    private BigDecimal unitPrice;

    @NotNull(message = "商品数量不能为空")
    @Min(value = 1, message = "商品数量必须大于 0")
    @Max(value = 9999, message = "单品数量不能超过 9999")
    @Schema(description = "购买数量", example = "2")
    private Integer quantity;
}
