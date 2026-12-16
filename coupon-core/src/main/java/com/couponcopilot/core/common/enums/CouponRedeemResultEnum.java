package com.couponcopilot.core.common.enums;

import com.couponcopilot.common.errorcode.BaseErrorCode;
import com.couponcopilot.common.exception.ServiceException;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public enum CouponRedeemResultEnum {
    MISSING(-1, BaseErrorCode.SERVICE_ERROR, "模板缓存已失效，请重试"),
    ENDED(-2, BaseErrorCode.COUPON_TEMPLATE_ENDED, "优惠券已下线或结束"),
    EMPTY(-3, BaseErrorCode.COUPON_STOCK_NOT_ENOUGH, "优惠券库存不足"),
    LIMITED(-4, BaseErrorCode.COUPON_RECEIVE_LIMIT_EXCEEDED, "已达到每人限领上限"),
    EARLY(-5, BaseErrorCode.COUPON_NOT_STARTED, "优惠券尚未到领取时间"),
    EXPIRED(-6, BaseErrorCode.COUPON_TEMPLATE_ENDED, "优惠券已过期"),
    WRONG_SHOP(-7, BaseErrorCode.COUPON_TEMPLATE_NOT_FOUND, "优惠券模板不存在"),
    INVALID(-8, BaseErrorCode.SERVICE_ERROR, "优惠券缓存数据异常"),
    PENDING(-10, BaseErrorCode.SERVICE_ERROR, "领取处理中，请稍后再试"),
    NEED_HISTORY(-9, BaseErrorCode.SERVICE_ERROR, "限领计数未就绪");

    private final int code;
    private final BaseErrorCode error;
    private final String message;

    public boolean matches(long value) {
        return code == value;
    }

    public static int requireSequence(long result) {
        if (result > 0 && result <= Integer.MAX_VALUE) {
            return (int) result;
        }
        for (CouponRedeemResultEnum value : values()) {
            if (value.matches(result)) {
                throw new ServiceException(value.message, value.error);
            }
        }
        throw new ServiceException("领券脚本返回值异常");
    }
}
