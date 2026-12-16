package com.couponcopilot.common.errorcode;

/**
 * 基础三级错误码枚举：A 客户端参数错误 / B 业务与系统错误 / C 下游远程服务错误。
 */
public enum BaseErrorCode implements IErrorCode {

    // ========== A: 客户端参数与校验错误 ==========
    CLIENT_ERROR("A000001", "请求参数校验失败"),
    REQUEST_BODY_ERROR("A000100", "请求体格式错误"),
    INVALID_TIME_RANGE("A000101", "时间参数非法"),
    INVALID_COUPON_RULE("A000102", "优惠券规则配置非法"),
    INVALID_IDEMPOTENT_KEY("A000103", "幂等键格式不正确"),
    IDEMPOTENT_KEY_CONFLICT("A000104", "同一个幂等键不能用于不同的请求参数"),
    NOT_FOUND("A000404", "请求资源不存在"),

    // ========== B: 业务状态与系统错误 ==========
    SUBMIT_IN_PROGRESS("B000002", "请求处理中，请稍后重试"),
    SUBMIT_RESULT_UNKNOWN("B000003", "操作可能已完成，请先核对业务结果，勿重复提交"),
    SERVICE_ERROR("B000001", "系统繁忙，请稍后再试"),
    COUPON_TEMPLATE_NOT_FOUND("B000101", "优惠券模板不存在"),
    COUPON_TEMPLATE_ENDED("B000102", "优惠券模板已结束"),
    COUPON_NOT_STARTED("B000103", "优惠券尚未到领取时间"),
    COUPON_STOCK_NOT_ENOUGH("B000201", "优惠券库存不足"),
    COUPON_RECEIVE_LIMIT_EXCEEDED("B000202", "已达到每人限领上限"),
    COUPON_ALREADY_LOCKED("B000301", "优惠券已被锁定"),
    USER_COUPON_NOT_FOUND("B000302", "用户优惠券不存在"),
    COUPON_STATE_INVALID("B000303", "优惠券状态不允许当前操作"),
    SETTLEMENT_ORDER_DUPLICATE("B000304", "该订单已存在优惠券结算记录"),
    SETTLEMENT_NOT_FOUND("B000305", "优惠券结算单不存在"),

    // ========== C: 下游与模型服务异常 ==========
    REMOTE_ERROR("C000001", "下游服务调用异常");

    private final String code;
    private final String message;

    BaseErrorCode(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override
    public String code() {
        return code;
    }

    @Override
    public String message() {
        return message;
    }
}
