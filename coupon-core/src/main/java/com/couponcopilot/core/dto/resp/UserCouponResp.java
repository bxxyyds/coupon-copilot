package com.couponcopilot.core.dto.resp;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户卡包优惠券详情响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "用户卡包优惠券详情响应")
public class UserCouponResp {

    @JsonSerialize(using = ToStringSerializer.class)
    @Schema(description = "用户领券记录ID")
    private Long id;

    @JsonSerialize(using = ToStringSerializer.class)
    @Schema(description = "用户ID")
    private Long userId;

    @JsonSerialize(using = ToStringSerializer.class)
    @Schema(description = "店铺ID")
    private Long shopId;

    @JsonSerialize(using = ToStringSerializer.class)
    @Schema(description = "优惠券模板ID")
    private Long couponTemplateId;

    @Schema(description = "优惠券名称")
    private String templateName;

    @Schema(description = "类型：0立减 1满减 2折扣")
    private Integer type;

    @Schema(description = "适用对象：0指定商品 1全店通用")
    private Integer target;

    @Schema(description = "商品编码")
    private String goodsCode;

    @Schema(description = "使用规则JSON")
    private String consumeRule;

    @Schema(description = "用户领取该模板的第N张")
    private Integer receiveCount;

    @Schema(description = "来源：0主动领券 1批量发券")
    private Integer source;

    @Schema(description = "状态：0未使用 1锁定中 2已使用 3已过期 4已撤回")
    private Integer status;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "领取时间")
    private LocalDateTime receiveTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "有效期开始时间")
    private LocalDateTime validStartTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "有效期结束时间")
    private LocalDateTime validEndTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Schema(description = "核销时间")
    private LocalDateTime useTime;
}
