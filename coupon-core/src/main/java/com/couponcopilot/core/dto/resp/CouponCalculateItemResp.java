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
 * 单张优惠券试算结果。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "单张优惠券试算结果")
public class CouponCalculateItemResp {

    @JsonSerialize(using = ToStringSerializer.class)
    @Schema(description = "用户领券记录ID")
    private Long userCouponId;

    @JsonSerialize(using = ToStringSerializer.class)
    @Schema(description = "优惠券模板ID")
    private Long couponTemplateId;

    @JsonSerialize(using = ToStringSerializer.class)
    @Schema(description = "店铺ID（0表示平台券）")
    private Long shopId;

    @Schema(description = "优惠券名称")
    private String templateName;

    @Schema(description = "类型：0立减 1满减 2折扣")
    private Integer type;

    @Schema(description = "适用对象：0指定商品 1全店通用")
    private Integer target;

    @Schema(description = "指定商品编码")
    private String goodsCode;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "有效期开始时间")
    private LocalDateTime validStartTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "有效期结束时间")
    private LocalDateTime validEndTime;

    @Schema(description = "当前订单是否可用")
    private Boolean available;

    @Schema(description = "是否为最优推荐券")
    private Boolean recommended;

    @Schema(description = "满足该券适用范围的商品小计金额")
    private BigDecimal eligibleAmount;

    @Schema(description = "预计优惠金额")
    private BigDecimal discountAmount;

    @Schema(description = "用券后预计实付金额")
    private BigDecimal payAmount;

    @Schema(description = "未达门槛时的凑单差额")
    private BigDecimal gapAmount;

    @Schema(description = "不可用原因")
    private String unavailableReason;
}
