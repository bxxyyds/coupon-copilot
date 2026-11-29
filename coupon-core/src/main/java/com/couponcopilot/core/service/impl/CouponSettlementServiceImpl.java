package com.couponcopilot.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.exception.ClientException;
import com.couponcopilot.core.common.enums.CouponTargetEnum;
import com.couponcopilot.core.common.enums.CouponTypeEnum;
import com.couponcopilot.core.common.enums.UserCouponStatusEnum;
import com.couponcopilot.core.dao.entity.CouponTemplateDO;
import com.couponcopilot.core.dao.entity.UserCouponDO;
import com.couponcopilot.core.dao.mapper.CouponTemplateMapper;
import com.couponcopilot.core.dao.mapper.UserCouponMapper;
import com.couponcopilot.core.dto.req.CartItemReq;
import com.couponcopilot.core.dto.req.CouponCalculateReq;
import com.couponcopilot.core.dto.resp.CouponCalculateItemResp;
import com.couponcopilot.core.dto.resp.CouponCalculateResp;
import com.couponcopilot.core.service.CouponSettlementService;
import com.couponcopilot.core.service.strategy.CouponCalculateStrategyFactory;
import com.couponcopilot.core.service.strategy.DiscountEvalResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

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
 * C 端优惠券结算试算服务实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CouponSettlementServiceImpl implements CouponSettlementService {

    private static final BigDecimal ZERO_AMOUNT = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    private final UserCouponMapper userCouponMapper;
    private final CouponTemplateMapper couponTemplateMapper;
    private final CouponCalculateStrategyFactory strategyFactory;
    private final ObjectMapper objectMapper;

    @Override
    public CouponCalculateResp calculateBestCoupon(CouponCalculateReq req) {
        UserContext.requireRole(UserRole.CUSTOMER);
        Long userId = UserContext.requireUserId();
        if (userId <= 0) {
            throw new ClientException("请求头 X-User-Id 必须大于 0");
        }

        Map<String, BigDecimal> goodsAmountMap = aggregateGoodsAmounts(req.getItems());
        BigDecimal originalAmount = goodsAmountMap.values().stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);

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

    private Map<String, BigDecimal> aggregateGoodsAmounts(List<CartItemReq> items) {
        Map<String, BigDecimal> map = new HashMap<>();
        for (CartItemReq item : items) {
            String goodsCode = item.getGoodsCode().trim();
            BigDecimal lineTotal = item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity()));
            map.merge(goodsCode, lineTotal, BigDecimal::add);
        }
        return map;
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
}
