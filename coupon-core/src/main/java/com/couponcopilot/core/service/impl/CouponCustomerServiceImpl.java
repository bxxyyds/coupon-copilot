package com.couponcopilot.core.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.errorcode.BaseErrorCode;
import com.couponcopilot.common.exception.ClientException;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.common.enums.CouponStatusEnum;
import com.couponcopilot.core.common.enums.UserCouponSourceEnum;
import com.couponcopilot.core.common.enums.UserCouponStatusEnum;
import com.couponcopilot.core.cache.CouponTemplateBloomFilter;
import com.couponcopilot.core.cache.CouponTemplateCache;
import com.couponcopilot.core.cache.CouponTemplateQueryLock;
import com.couponcopilot.core.dao.entity.CouponTemplateDO;
import com.couponcopilot.core.dao.entity.UserCouponDO;
import com.couponcopilot.core.dao.mapper.CouponTemplateMapper;
import com.couponcopilot.core.dao.mapper.UserCouponMapper;
import com.couponcopilot.core.dto.req.CouponRedeemReq;
import com.couponcopilot.core.dto.req.CouponSearchReq;
import com.couponcopilot.core.dto.req.UserCouponPageReq;
import com.couponcopilot.core.dto.resp.CouponTemplateResp;
import com.couponcopilot.core.dto.resp.PageResp;
import com.couponcopilot.core.dto.resp.UserCouponResp;
import com.couponcopilot.core.service.CouponCustomerService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * C 端查券、搜券、领券与我的卡包服务实现（v0.1 直连 MySQL）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CouponCustomerServiceImpl implements CouponCustomerService {

    private final CouponTemplateMapper couponTemplateMapper;
    private final UserCouponMapper userCouponMapper;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final CouponTemplateCache cache;
    private final CouponTemplateBloomFilter bloom;
    private final CouponTemplateQueryLock queryLock;

    @Override
    public CouponTemplateResp getTemplateDetail(Long shopId, Long templateId) {
        if (shopId == null || shopId < 0) {
            throw new ClientException("店铺ID不能小于 0");
        }
        if (templateId == null) {
            throw new ClientException("优惠券模板ID不能为空");
        }
        CouponTemplateResp cached = readCachedDetail(shopId, templateId);
        if (cached != null) {
            return cached;
        }
        if (bloom.definitelyAbsent(shopId, templateId)) {
            throw new ServiceException("优惠券模板不存在", BaseErrorCode.COUPON_TEMPLATE_NOT_FOUND);
        }
        return queryLock.execute(templateId,
                () -> recheckDetail(shopId, templateId, true),
                () -> recheckDetail(shopId, templateId, false));
    }

    private CouponTemplateResp readCachedDetail(Long shopId, Long templateId) {
        CouponTemplateResp detail = cache.get(shopId, templateId);
        if (detail == null && cache.isMissing(shopId, templateId)) {
            throw new ServiceException("优惠券模板不存在", BaseErrorCode.COUPON_TEMPLATE_NOT_FOUND);
        }
        return detail;
    }

    private CouponTemplateResp recheckDetail(Long shopId, Long templateId, boolean allowDatabase) {
        // 等锁期间其他线程可能已经回填详情或空值。超时者只能读缓存。
        CouponTemplateResp cached = readCachedDetail(shopId, templateId);
        if (cached != null) {
            return cached;
        }
        if (!allowDatabase) {
            throw new ServiceException(BaseErrorCode.SERVICE_ERROR);
        }
        CouponTemplateDO template = selectTemplateByShopAndId(shopId, templateId);
        if (template == null) {
            cache.markMissing(shopId, templateId);
            throw new ServiceException("优惠券模板不存在", BaseErrorCode.COUPON_TEMPLATE_NOT_FOUND);
        }
        CouponTemplateResp detail = CouponTemplateResp.from(template);
        cache.put(detail);
        return detail;
    }

    @Override
    public PageResp<CouponTemplateResp> searchCoupons(CouponSearchReq req) {
        String keyword = StringUtils.hasText(req.getKeyword()) ? req.getKeyword().trim() : null;
        String goodsCode = StringUtils.hasText(req.getGoodsCode()) ? req.getGoodsCode().trim() : null;
        LambdaQueryWrapper<CouponTemplateDO> wrapper = Wrappers.lambdaQuery(CouponTemplateDO.class)
                .eq(CouponTemplateDO::getStatus, CouponStatusEnum.ACTIVE.getCode())
                .gt(CouponTemplateDO::getValidEndTime, LocalDateTime.now())
                .eq(req.getShopId() != null, CouponTemplateDO::getShopId, req.getShopId())
                .like(keyword != null, CouponTemplateDO::getName, keyword)
                .eq(goodsCode != null, CouponTemplateDO::getGoodsCode, goodsCode)
                .eq(req.getType() != null, CouponTemplateDO::getType, req.getType())
                .eq(req.getTarget() != null, CouponTemplateDO::getTarget, req.getTarget())
                .orderByDesc(CouponTemplateDO::getCreateTime, CouponTemplateDO::getId);

        Page<CouponTemplateDO> page = couponTemplateMapper.selectPage(
                new Page<>(req.getCurrent(), req.getSize()), wrapper);
        List<CouponTemplateResp> records = page.getRecords().stream()
                .map(CouponTemplateResp::from)
                .toList();
        return PageResp.of(page.getCurrent(), page.getSize(), page.getTotal(), records);
    }

    @Override
    public UserCouponResp redeemCoupon(CouponRedeemReq req) {
        UserContext.requireRole(UserRole.CUSTOMER);
        Long userId = requireCustomerUserId();

        CouponTemplateDO template = selectTemplateByShopAndId(req.getShopId(), req.getTemplateId());
        if (template == null) {
            throw new ServiceException("优惠券模板不存在", BaseErrorCode.COUPON_TEMPLATE_NOT_FOUND);
        }
        if (!CouponStatusEnum.ACTIVE.getCode().equals(template.getStatus())) {
            throw new ServiceException("优惠券已下线或结束", BaseErrorCode.COUPON_TEMPLATE_ENDED);
        }

        LocalDateTime now = LocalDateTime.now();
        if (now.isBefore(template.getValidStartTime())) {
            throw new ServiceException("优惠券尚未到领取时间", BaseErrorCode.COUPON_NOT_STARTED);
        }
        if (!template.getValidEndTime().isAfter(now)) {
            throw new ServiceException("优惠券已过期", BaseErrorCode.COUPON_TEMPLATE_ENDED);
        }

        int limitPerPerson = parseLimitPerPerson(template.getReceiveRule());
        Long receivedCount = userCouponMapper.selectCount(Wrappers.lambdaQuery(UserCouponDO.class)
                .eq(UserCouponDO::getUserId, userId)
                .eq(UserCouponDO::getCouponTemplateId, template.getId()));
        if (receivedCount >= limitPerPerson) {
            throw new ServiceException("已达到每人限领上限", BaseErrorCode.COUPON_RECEIVE_LIMIT_EXCEEDED);
        }

        UserCouponDO saved;
        try {
            // 仅将扣库存 + 写用户券放入编程式事务，任一步失败自动回滚库存
            saved = transactionTemplate.execute(status -> {
                int updated = couponTemplateMapper.decrementStock(req.getShopId(), req.getTemplateId());
                if (updated == 0) {
                    throw new ServiceException("优惠券库存不足", BaseErrorCode.COUPON_STOCK_NOT_ENOUGH);
                }
                UserCouponDO userCoupon = UserCouponDO.builder()
                        .userId(userId)
                        .shopId(template.getShopId())
                        .couponTemplateId(template.getId())
                        .receiveCount((int) (receivedCount + 1))
                        .receiveTime(now)
                        .validStartTime(template.getValidStartTime())
                        .validEndTime(template.getValidEndTime())
                        .source(UserCouponSourceEnum.ACTIVE_REDEEM.getCode())
                        .status(UserCouponStatusEnum.UNUSED.getCode())
                        .build();
                userCouponMapper.insert(userCoupon);
                return userCoupon;
            });
        } catch (DuplicateKeyException ex) {
            throw new ServiceException("领取请求过于频繁或已达限领上限，请重试", BaseErrorCode.COUPON_RECEIVE_LIMIT_EXCEEDED);
        }

        if (saved == null) {
            throw new ServiceException("领券失败，请稍后重试");
        }
        cache.invalidate(req.getTemplateId());
        log.info("Redeemed coupon userCouponId={}, userId={}, shopId={}, templateId={}, receiveCount={}",
                saved.getId(), userId, template.getShopId(), template.getId(), saved.getReceiveCount());
        return toUserCouponResp(saved, template);
    }

    @Override
    public PageResp<UserCouponResp> pageUserCoupons(UserCouponPageReq req) {
        UserContext.requireRole(UserRole.CUSTOMER);
        Long userId = requireCustomerUserId();

        LambdaQueryWrapper<UserCouponDO> wrapper = Wrappers.lambdaQuery(UserCouponDO.class)
                .eq(UserCouponDO::getUserId, userId)
                .eq(req.getStatus() != null, UserCouponDO::getStatus, req.getStatus())
                .orderByDesc(UserCouponDO::getReceiveTime, UserCouponDO::getId);

        Page<UserCouponDO> page = userCouponMapper.selectPage(
                new Page<>(req.getCurrent(), req.getSize()), wrapper);
        List<UserCouponDO> userCoupons = page.getRecords();
        Map<Long, CouponTemplateDO> templateMap =
                CouponTemplateMapper.selectMapByShopGroup(couponTemplateMapper, userCoupons);

        List<UserCouponResp> records = userCoupons.stream()
                .map(uc -> toUserCouponResp(uc, templateMap.get(uc.getCouponTemplateId())))
                .toList();
        return PageResp.of(page.getCurrent(), page.getSize(), page.getTotal(), records);
    }

    private Long requireCustomerUserId() {
        Long userId = UserContext.requireUserId();
        if (userId <= 0) {
            throw new ClientException("请求头 X-User-Id 必须大于 0");
        }
        return userId;
    }

    private CouponTemplateDO selectTemplateByShopAndId(Long shopId, Long templateId) {
        return couponTemplateMapper.selectOne(Wrappers.lambdaQuery(CouponTemplateDO.class)
                .eq(CouponTemplateDO::getShopId, shopId)
                .eq(CouponTemplateDO::getId, templateId));
    }

    private int parseLimitPerPerson(String receiveRule) {
        try {
            JsonNode node = objectMapper.readTree(receiveRule);
            JsonNode limitNode = node != null ? node.get("limitPerPerson") : null;
            if (limitNode == null || !limitNode.isIntegralNumber() || limitNode.longValue() < 1) {
                throw new ServiceException("优惠券领取规则异常");
            }
            return limitNode.intValue();
        } catch (JsonProcessingException ex) {
            throw new ServiceException("优惠券领取规则解析异常");
        }
    }

    private UserCouponResp toUserCouponResp(UserCouponDO userCoupon, CouponTemplateDO template) {
        return UserCouponResp.builder()
                .id(userCoupon.getId())
                .userId(userCoupon.getUserId())
                .shopId(userCoupon.getShopId())
                .couponTemplateId(userCoupon.getCouponTemplateId())
                .templateName(template != null ? template.getName() : null)
                .type(template != null ? template.getType() : null)
                .target(template != null ? template.getTarget() : null)
                .goodsCode(template != null ? template.getGoodsCode() : null)
                .consumeRule(template != null ? template.getConsumeRule() : null)
                .receiveCount(userCoupon.getReceiveCount())
                .source(userCoupon.getSource())
                .status(userCoupon.getStatus())
                .receiveTime(userCoupon.getReceiveTime())
                .validStartTime(userCoupon.getValidStartTime())
                .validEndTime(userCoupon.getValidEndTime())
                .useTime(userCoupon.getUseTime())
                .build();
    }
}
