package com.couponcopilot.core.dto.resp;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 优惠券锁定、核销与退款结算单响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "优惠券结算单响应")
public class CouponSettlementResp {

    @JsonSerialize(using = ToStringSerializer.class)
    @Schema(description = "结算单ID")
    private Long id;

    @Schema(description = "业务订单号")
    private String orderId;

    @JsonSerialize(using = ToStringSerializer.class)
    @Schema(description = "用户ID")
    private Long userId;

    @JsonSerialize(using = ToStringSerializer.class)
    @Schema(description = "用户优惠券ID")
    private Long userCouponId;

    @JsonSerialize(using = ToStringSerializer.class)
    @Schema(description = "优惠券模板ID")
    private Long couponTemplateId;

    @Schema(description = "订单原价")
    private BigDecimal originalAmount;

    @Schema(description = "优惠金额")
    private BigDecimal discountAmount;

    @Schema(description = "实付金额")
    private BigDecimal payAmount;

    @Schema(description = "结算单状态：0锁定中 1已核销 2已退款")
    private Integer status;

    @Schema(description = "用户优惠券最新状态：0未使用 1锁定中 2已使用 3已过期")
    private Integer userCouponStatus;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "核销时间")
    private LocalDateTime useTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
