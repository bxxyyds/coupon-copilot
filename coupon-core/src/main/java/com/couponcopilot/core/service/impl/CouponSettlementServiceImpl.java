package com.couponcopilot.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.errorcode.BaseErrorCode;
import com.couponcopilot.common.exception.ClientException;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.common.enums.CouponTargetEnum;
import com.couponcopilot.core.common.enums.CouponTypeEnum;
import com.couponcopilot.core.common.enums.SettlementStatusEnum;
import com.couponcopilot.core.common.enums.UserCouponStatusEnum;
import com.couponcopilot.core.dao.entity.CouponSettlementDO;
import com.couponcopilot.core.dao.entity.CouponTemplateDO;
import com.couponcopilot.core.dao.entity.UserCouponDO;
import com.couponcopilot.core.dao.mapper.CouponSettlementMapper;
import com.couponcopilot.core.dao.mapper.CouponTemplateMapper;
import com.couponcopilot.core.dao.mapper.UserCouponMapper;
import com.couponcopilot.core.dto.req.CartItemReq;
import com.couponcopilot.core.dto.req.CouponCalculateReq;
import com.couponcopilot.core.dto.req.CouponLockReq;
import com.couponcopilot.core.dto.req.CouponSettlementOrderReq;
import com.couponcopilot.core.dto.resp.CouponCalculateItemResp;
import com.couponcopilot.core.dto.resp.CouponCalculateResp;
import com.couponcopilot.core.dto.resp.CouponSettlementResp;
import com.couponcopilot.core.service.CouponSettlementService;
import com.couponcopilot.core.service.strategy.CouponCalculateStrategyFactory;
import com.couponcopilot.core.service.strategy.DiscountEvalResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * C 端优惠券结算试算、锁定、核销与退款服务实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CouponSettlementServiceImpl implements CouponSettlementService {

    private static final BigDecimal ZERO_AMOUNT = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    private final UserCouponMapper userCouponMapper;
    private final CouponTemplateMapper couponTemplateMapper;
    private final CouponSettlementMapper couponSettlementMapper;
    private final TransactionTemplate transactionTemplate;
    private final CouponCalculateStrategyFactory strategyFactory;
    private final ObjectMapper objectMapper;

    @Override
    public CouponCalculateResp calculateBestCoupon(CouponCalculateReq req) {
        Long userId = requireCustomerUserId();
        Map<String, BigDecimal> goodsAmountMap = aggregateGoodsAmounts(req.getItems());
        BigDecimal originalAmount = sumOriginalAmount(goodsAmountMap);

        List<UserCouponDO> userCoupons = userCouponMapper.selectList(Wrappers.lambdaQuery(UserCouponDO.class)
                .eq(UserCouponDO::getUserId, userId)
                .eq(UserCouponDO::getStatus, UserCouponStatusEnum.UNUSED.getCode()));
        if (userCoupons.isEmpty()) {
            return CouponCalculateResp.builder()
                    .originalAmount(originalAmount)
                    .bestCoupon(null)
                    .available(Collections.emptyList())
                    .unavailable(Collections.emptyList())
                    .build();
        }

        Map<Long, CouponTemplateDO> templateMap =
                CouponTemplateMapper.selectMapByShopGroup(couponTemplateMapper, userCoupons);

        LocalDateTime now = LocalDateTime.now();
        List<CouponCalculateItemResp> available = new ArrayList<>();
        List<CouponCalculateItemResp> unavailable = new ArrayList<>();

        for (UserCouponDO uc : userCoupons) {
            CouponTemplateDO template = templateMap.get(uc.getCouponTemplateId());
            CouponCalculateItemResp evalItem = evaluateCoupon(uc, template, req.getShopId(),
                    originalAmount, goodsAmountMap, now);
            if (Boolean.TRUE.equals(evalItem.getAvailable())) {
                available.add(evalItem);
            } else {
                unavailable.add(evalItem);
            }
        }

        // 可用券按“优惠金额降序 -> 临期优先 -> 用户券ID升序”排列
        available.sort(Comparator.comparing(CouponCalculateItemResp::getDiscountAmount, Comparator.reverseOrder())
                .thenComparing(CouponCalculateItemResp::getValidEndTime, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(CouponCalculateItemResp::getUserCouponId, Comparator.nullsLast(Comparator.naturalOrder())));
        unavailable.sort(Comparator.comparing(CouponCalculateItemResp::getUserCouponId,
                Comparator.nullsLast(Comparator.naturalOrder())));

        CouponCalculateItemResp bestCoupon = null;
        if (!available.isEmpty()) {
            bestCoupon = available.get(0);
            bestCoupon.setRecommended(true);
        }

        return CouponCalculateResp.builder()
                .originalAmount(originalAmount)
                .bestCoupon(bestCoupon)
                .available(available)
                .unavailable(unavailable)
                .build();
    }

    @Override
    public CouponSettlementResp lockCoupon(CouponLockReq req) {
        Long userId = requireCustomerUserId();
        UserCouponDO userCoupon = selectUserCoupon(userId, req.getUserCouponId());
        if (userCoupon == null) {
            throw new ServiceException("用户优惠券不存在", BaseErrorCode.USER_COUPON_NOT_FOUND);
        }
        if (UserCouponStatusEnum.LOCKED.getCode().equals(userCoupon.getStatus())) {
            throw new ServiceException("优惠券已被锁定", BaseErrorCode.COUPON_ALREADY_LOCKED);
        }
        if (!UserCouponStatusEnum.UNUSED.getCode().equals(userCoupon.getStatus())) {
            throw new ServiceException("优惠券当前状态不可锁定", BaseErrorCode.COUPON_STATE_INVALID);
        }

        LocalDateTime now = LocalDateTime.now();
        if (now.isBefore(userCoupon.getValidStartTime())) {
            throw new ServiceException("优惠券尚未到生效时间", BaseErrorCode.COUPON_NOT_STARTED);
        }
        if (!userCoupon.getValidEndTime().isAfter(now)) {
            throw new ServiceException("优惠券已过期", BaseErrorCode.COUPON_TEMPLATE_ENDED);
        }

        CouponTemplateDO template = couponTemplateMapper.selectOne(Wrappers.lambdaQuery(CouponTemplateDO.class)
                .eq(CouponTemplateDO::getShopId, userCoupon.getShopId())
                .eq(CouponTemplateDO::getId, userCoupon.getCouponTemplateId()));
        Map<String, BigDecimal> goodsAmountMap = aggregateGoodsAmounts(req.getItems());
        BigDecimal originalAmount = sumOriginalAmount(goodsAmountMap);

        CouponCalculateItemResp eval = evaluateCoupon(userCoupon, template, req.getShopId(),
                originalAmount, goodsAmountMap, now);
        if (!Boolean.TRUE.equals(eval.getAvailable())) {
            throw new ServiceException("该优惠券当前不可用：" + eval.getUnavailableReason(),
                    BaseErrorCode.COUPON_STATE_INVALID);
        }

        String trimmedOrderId = req.getOrderId().trim();
        CouponSettlementDO saved;
        try {
            saved = transactionTemplate.execute(status -> {
                int locked = userCouponMapper.lockCoupon(userId, userCoupon.getId());
                if (locked == 0) {
                    throw new ServiceException("优惠券已被锁定或状态已变更", BaseErrorCode.COUPON_ALREADY_LOCKED);
                }
                CouponSettlementDO settlement = CouponSettlementDO.builder()
                        .orderId(trimmedOrderId)
                        .userId(userId)
                        .userCouponId(userCoupon.getId())
                        .couponTemplateId(userCoupon.getCouponTemplateId())
                        .originalAmount(originalAmount)
                        .discountAmount(eval.getDiscountAmount())
                        .payAmount(eval.getPayAmount())
                        .status(SettlementStatusEnum.LOCKED.getCode())
                        .build();
                couponSettlementMapper.insert(settlement);
                return settlement;
            });
        } catch (DuplicateKeyException ex) {
            throw new ServiceException("该订单已存在优惠券结算记录，请勿重复锁定",
                    BaseErrorCode.SETTLEMENT_ORDER_DUPLICATE);
        }

        if (saved == null) {
            throw new ServiceException("锁定优惠券失败，请重试");
        }
        log.info("Locked coupon settlementId={}, orderId={}, userId={}, userCouponId={}, discount={}",
                saved.getId(), trimmedOrderId, userId, userCoupon.getId(), saved.getDiscountAmount());
        return toSettlementResp(saved, UserCouponStatusEnum.LOCKED.getCode(), null);
    }

    @Override
    public CouponSettlementResp verifyCoupon(CouponSettlementOrderReq req) {
        Long userId = requireCustomerUserId();
        CouponSettlementDO settlement = requireSettlement(userId, req.getOrderId().trim());
        if (!SettlementStatusEnum.LOCKED.getCode().equals(settlement.getStatus())) {
            throw new ServiceException("结算单当前状态不允许核销", BaseErrorCode.COUPON_STATE_INVALID);
        }

        LocalDateTime useTime = LocalDateTime.now();
        transactionTemplate.executeWithoutResult(status -> {
            if (couponSettlementMapper.verifySettlement(settlement.getId(), userId) == 0) {
                throw new ServiceException("结算单状态已变更，核销失败", BaseErrorCode.COUPON_STATE_INVALID);
            }
            if (userCouponMapper.verifyCoupon(userId, settlement.getUserCouponId(), useTime) == 0) {
                throw new ServiceException("用户优惠券状态异常，核销失败", BaseErrorCode.COUPON_STATE_INVALID);
            }
        });

        settlement.setStatus(SettlementStatusEnum.VERIFIED.getCode());
        log.info("Verified coupon settlementId={}, orderId={}, userId={}, userCouponId={}",
                settlement.getId(), settlement.getOrderId(), userId, settlement.getUserCouponId());
        return toSettlementResp(settlement, UserCouponStatusEnum.USED.getCode(), useTime);
    }

    @Override
    public CouponSettlementResp refundCoupon(CouponSettlementOrderReq req) {
        Long userId = requireCustomerUserId();
        CouponSettlementDO settlement = requireSettlement(userId, req.getOrderId().trim());
        if (SettlementStatusEnum.REFUNDED.getCode().equals(settlement.getStatus())) {
            throw new ServiceException("该订单已完成退款回滚，请勿重复操作", BaseErrorCode.COUPON_STATE_INVALID);
        }

        UserCouponDO userCoupon = selectUserCoupon(userId, settlement.getUserCouponId());
        if (userCoupon == null) {
            throw new ServiceException("关联用户优惠券不存在", BaseErrorCode.USER_COUPON_NOT_FOUND);
        }

        // 未过期恢复为未使用，已过期置为已过期（防止过期券通过退款重新激活）
        int targetStatus = userCoupon.getValidEndTime().isAfter(LocalDateTime.now())
                ? UserCouponStatusEnum.UNUSED.getCode()
                : UserCouponStatusEnum.EXPIRED.getCode();

        transactionTemplate.executeWithoutResult(status -> {
            if (couponSettlementMapper.refundSettlement(settlement.getId(), userId) == 0) {
                throw new ServiceException("结算单状态已变更，退款失败", BaseErrorCode.COUPON_STATE_INVALID);
            }
            if (userCouponMapper.rollbackCoupon(userId, userCoupon.getId(), targetStatus) == 0) {
                throw new ServiceException("用户优惠券状态异常，退款失败", BaseErrorCode.COUPON_STATE_INVALID);
            }
        });

        settlement.setStatus(SettlementStatusEnum.REFUNDED.getCode());
        log.info("Refunded coupon settlementId={}, orderId={}, userId={}, userCouponId={}, targetStatus={}",
                settlement.getId(), settlement.getOrderId(), userId, userCoupon.getId(), targetStatus);
        return toSettlementResp(settlement, targetStatus, null);
    }

    private Long requireCustomerUserId() {
        UserContext.requireRole(UserRole.CUSTOMER);
        Long userId = UserContext.requireUserId();
        if (userId <= 0) {
            throw new ClientException("请求头 X-User-Id 必须大于 0");
        }
        return userId;
    }

    private UserCouponDO selectUserCoupon(Long userId, Long userCouponId) {
        return userCouponMapper.selectOne(Wrappers.lambdaQuery(UserCouponDO.class)
                .eq(UserCouponDO::getUserId, userId)
                .eq(UserCouponDO::getId, userCouponId));
    }

    private CouponSettlementDO requireSettlement(Long userId, String orderId) {
        CouponSettlementDO settlement = couponSettlementMapper.selectOne(Wrappers.lambdaQuery(CouponSettlementDO.class)
                .eq(CouponSettlementDO::getOrderId, orderId)
                .eq(CouponSettlementDO::getUserId, userId));
        if (settlement == null) {
            throw new ServiceException("优惠券结算单不存在", BaseErrorCode.SETTLEMENT_NOT_FOUND);
        }
        return settlement;
    }

    private Map<String, BigDecimal> aggregateGoodsAmounts(List<CartItemReq> items) {
        Map<String, BigDecimal> map = new HashMap<>();
        for (CartItemReq item : items) {
            String goodsCode = item.getGoodsCode().trim();
            BigDecimal lineTotal = item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity()));
            map.merge(goodsCode, lineTotal, BigDecimal::add);
        }
        return map;
    }

    private BigDecimal sumOriginalAmount(Map<String, BigDecimal> goodsAmountMap) {
        return goodsAmountMap.values().stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }

    private CouponCalculateItemResp evaluateCoupon(UserCouponDO uc,
                                                   CouponTemplateDO template,
                                                   Long targetShopId,
                                                   BigDecimal originalAmount,
                                                   Map<String, BigDecimal> goodsAmountMap,
                                                   LocalDateTime now) {
        if (template == null) {
            return buildUnavailable(uc, null, originalAmount, ZERO_AMOUNT, null, "优惠券模板已失效");
        }
        if (now.isBefore(uc.getValidStartTime())) {
            return buildUnavailable(uc, template, originalAmount, ZERO_AMOUNT, null, "优惠券尚未到生效时间");
        }
        if (!uc.getValidEndTime().isAfter(now)) {
            return buildUnavailable(uc, template, originalAmount, ZERO_AMOUNT, null, "优惠券已过期");
        }
        if (targetShopId != null
                && !Long.valueOf(0L).equals(template.getShopId())
                && !targetShopId.equals(template.getShopId())) {
            return buildUnavailable(uc, template, originalAmount, ZERO_AMOUNT, null,
                    "仅限店铺 " + template.getShopId() + " 使用");
        }

        BigDecimal eligibleAmount;
        if (CouponTargetEnum.SPECIFIC_GOODS.getCode().equals(template.getTarget())) {
            BigDecimal matched = goodsAmountMap.get(template.getGoodsCode());
            if (matched == null || matched.compareTo(BigDecimal.ZERO) <= 0) {
                return buildUnavailable(uc, template, originalAmount, ZERO_AMOUNT, null,
                        "仅限指定商品（" + template.getGoodsCode() + "）使用");
            }
            eligibleAmount = matched.setScale(2, RoundingMode.HALF_UP);
        } else {
            eligibleAmount = originalAmount;
        }

        CouponTypeEnum couponType = CouponTypeEnum.of(template.getType());
        if (couponType == null) {
            return buildUnavailable(uc, template, originalAmount, eligibleAmount, null, "不支持的优惠券类型");
        }

        JsonNode consumeNode = parseJson(template.getConsumeRule());
        if (consumeNode == null) {
            return buildUnavailable(uc, template, originalAmount, eligibleAmount, null, "优惠券规则配置异常");
        }

        DiscountEvalResult evalResult = strategyFactory.getStrategy(couponType).calculate(eligibleAmount, consumeNode);
        if (!evalResult.isAvailable()) {
            return buildUnavailable(uc, template, originalAmount, eligibleAmount,
                    evalResult.getGapAmount(), evalResult.getUnavailableReason());
        }

        BigDecimal discount = evalResult.getDiscountAmount();
        BigDecimal payAmount = originalAmount.subtract(discount).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        return CouponCalculateItemResp.builder()
                .userCouponId(uc.getId())
                .couponTemplateId(uc.getCouponTemplateId())
                .shopId(uc.getShopId())
                .templateName(template.getName())
                .type(template.getType())
                .target(template.getTarget())
                .goodsCode(template.getGoodsCode())
                .validStartTime(uc.getValidStartTime())
                .validEndTime(uc.getValidEndTime())
                .available(true)
                .recommended(false)
                .eligibleAmount(eligibleAmount)
                .discountAmount(discount)
                .payAmount(payAmount)
                .build();
    }

    private JsonNode parseJson(String rawJson) {
        if (rawJson == null) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(rawJson);
            return node != null && node.isObject() ? node : null;
        } catch (JsonProcessingException ex) {
            log.warn("Failed to parse consumeRule json: {}", rawJson, ex);
            return null;
        }
    }

    private CouponCalculateItemResp buildUnavailable(UserCouponDO uc,
                                                     CouponTemplateDO template,
                                                     BigDecimal originalAmount,
                                                     BigDecimal eligibleAmount,
                                                     BigDecimal gapAmount,
                                                     String reason) {
        return CouponCalculateItemResp.builder()
                .userCouponId(uc.getId())
                .couponTemplateId(uc.getCouponTemplateId())
                .shopId(uc.getShopId())
                .templateName(template != null ? template.getName() : null)
                .type(template != null ? template.getType() : null)
                .target(template != null ? template.getTarget() : null)
                .goodsCode(template != null ? template.getGoodsCode() : null)
                .validStartTime(uc.getValidStartTime())
                .validEndTime(uc.getValidEndTime())
                .available(false)
                .recommended(false)
                .eligibleAmount(eligibleAmount)
                .discountAmount(ZERO_AMOUNT)
                .payAmount(originalAmount)
                .gapAmount(gapAmount)
                .unavailableReason(reason)
                .build();
    }

    private CouponSettlementResp toSettlementResp(CouponSettlementDO settlement,
                                                  Integer userCouponStatus,
                                                  LocalDateTime useTime) {
        return CouponSettlementResp.builder()
                .id(settlement.getId())
                .orderId(settlement.getOrderId())
                .userId(settlement.getUserId())
                .userCouponId(settlement.getUserCouponId())
                .couponTemplateId(settlement.getCouponTemplateId())
                .originalAmount(settlement.getOriginalAmount())
                .discountAmount(settlement.getDiscountAmount())
                .payAmount(settlement.getPayAmount())
                .status(settlement.getStatus())
                .userCouponStatus(userCouponStatus)
                .useTime(useTime)
                .createTime(settlement.getCreateTime())
                .updateTime(settlement.getUpdateTime())
                .build();
    }
}
