package com.couponcopilot.core.cache;

import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.common.enums.CouponRedeemResultEnum;
import com.couponcopilot.core.dao.mapper.UserCouponMapper;
import com.couponcopilot.core.dto.resp.CouponTemplateResp;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class CouponRedeemCache {
    private static final String REDEEM = script("redeem");
    private static final String ROLLBACK = script("redeem-rollback");
    private static final String INCREASE = script("stock-increase");
    private static final String TERMINATE = script("terminate");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final RedissonClient redis;
    private final UserCouponMapper userCouponMapper;

    public int reserve(CouponTemplateResp template, Long userId, int limit, Long msgId) {
        Long id = template.getId();
        List<Object> keys = keys(id, userId);
        String shop = template.getShopId().toString();
        String start = epoch(template.getValidStartTime());
        String end = epoch(template.getValidEndTime());
        String max = Integer.toString(limit);
        long result = eval(REDEEM, keys, shop, start, end, max, userId.toString(), msgId.toString());
        if (CouponRedeemResultEnum.NEED_HISTORY.matches(result)) {
            int history = userCouponMapper.maxReceiveCount(userId, id);
            result = eval(REDEEM, keys, shop, start, end, max, userId.toString(), msgId.toString(), Integer.toString(history));
        }
        return CouponRedeemResultEnum.requireSequence(result);
    }

    // 在读数据库之前检查，避免读完旧库存后消费者刚好完成，导致旧值回填。
    public boolean hasPending(Long templateId) {
        try {
            return redis.getMap(RedisKeyConstants.REDEEM_PENDING + templateId).isExists();
        } catch (RedisException ex) {
            log.warn("Cannot verify pending reservations for template={}", templateId, ex);
            return true;
        }
    }

    public void complete(Long templateId, Long userId, Long msgId) {
        eval(ROLLBACK, keys(templateId, userId), "0", "complete", userId.toString(), msgId.toString());
    }

    public void rollback(Long templateId, Long userId, int sequence, Long msgId) {
        try {
            long restored = eval(ROLLBACK, keys(templateId, userId), Integer.toString(sequence),
                    "rollback", userId.toString(), msgId.toString());
            if (restored != 1) {
                log.error("Reservation changed, reconcile template={}, user={}, sequence={}", templateId, userId, sequence);
            }
        } catch (RuntimeException ex) {
            log.error("Rollback failed, reconcile template={}, user={}, sequence={}", templateId, userId, sequence, ex);
        }
    }

    public boolean increase(Long templateId, int delta) {
        return sync(templateId, INCREASE, Integer.toString(delta), FORMAT.format(LocalDateTime.now(ZONE))) == 1;
    }

    public void terminate(Long templateId) {
        sync(templateId, TERMINATE, FORMAT.format(LocalDateTime.now(ZONE)));
    }

    private long sync(Long id, String script, String... args) {
        try {
            long result = eval(script, List.of(RedisKeyConstants.TEMPLATE_INFO + id), args);
            if (result < 0) {
                throw new ServiceException("缓存状态异常");
            }
            return result;
        } catch (RuntimeException ex) {
            log.error("DB already updated, reconcile template={}", id, ex);
            throw new ServiceException("数据库已更新，缓存同步异常，请核对后再操作");
        }
    }

    private long eval(String script, List<Object> keys, String... args) {
        try {
            return redis.getScript().<Long>eval(RScript.Mode.READ_WRITE, script,
                    RScript.ReturnType.LONG, keys, (Object[]) args);
        } catch (RedisException ex) {
            log.error("Redis script failed, result uncertain, keys={}", keys, ex);
            throw new ServiceException("领券服务暂不可用");
        }
    }

    private List<Object> keys(Long templateId, Long userId) {
        return List.of(RedisKeyConstants.TEMPLATE_INFO + templateId,
                RedisKeyConstants.USER_LIMIT + userId + ":" + templateId,
                RedisKeyConstants.REDEEM_PENDING + templateId);
    }

    private String epoch(LocalDateTime time) {
        return Long.toString(time.atZone(ZONE).toEpochSecond());
    }

    private static String script(String name) {
        try {
            return new ClassPathResource("lua/coupon-" + name + ".lua").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
