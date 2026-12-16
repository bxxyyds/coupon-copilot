package com.couponcopilot.core.cache;

import com.couponcopilot.core.dto.resp.CouponTemplateResp;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.BatchOptions;
import org.redisson.api.RBatch;
import org.redisson.api.RMapAsync;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.Objects;

@Slf4j
@Component
@RequiredArgsConstructor
public class CouponTemplateCache {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final TypeReference<Map<String, String>> FIELDS = new TypeReference<>() {};

    private final RedissonClient redis;
    private final ObjectMapper mapper;

    public CouponTemplateResp get(Long shopId, Long templateId) {
        try {
            Map<String, String> fields = redis.<String, String>getMap(key(templateId)).readAllMap();
            // Key 只有模板 ID，必须另外核对店铺。错店请求不能删除其他店铺的缓存。
            if (!shopId.toString().equals(fields.get("shopId"))
                    || !templateId.toString().equals(fields.get("id"))) {
                return null;
            }
            CouponTemplateResp detail = mapper.convertValue(fields, CouponTemplateResp.class);
            if (detail.getStock() == null || detail.getStatus() == null || detail.getValidEndTime() == null
                    || !detail.getValidEndTime().atZone(ZONE).toInstant().isAfter(Instant.now())) {
                return null;
            }
            return detail;
        } catch (RuntimeException ex) {
            log.warn("Template cache read failed, falling back to DB, id={}, error={}", templateId, ex.toString());
            return null;
        }
    }

    public void put(CouponTemplateResp detail) {
        Instant end = detail.getValidEndTime().atZone(ZONE).toInstant();
        if (!end.isAfter(Instant.now())) {
            return;
        }
        try {
            Map<String, String> fields = mapper.convertValue(detail, FIELDS);
            fields.values().removeIf(Objects::isNull);
            // 同一个 Redis 事务写 Hash 并设置绝对过期时间，避免中途断开留下永久键。
            RBatch batch = redis.createBatch(BatchOptions.defaults()
                    .executionMode(BatchOptions.ExecutionMode.IN_MEMORY_ATOMIC));
            RMapAsync<String, String> hash = batch.getMap(key(detail.getId()));
            // 只有初始化能写入库存和状态，后续刷新不能覆盖并发预扣或下线。
            String stock = fields.remove("stock");
            String status = fields.remove("status");
            hash.putAllAsync(fields);
            hash.fastPutIfAbsentAsync("stock", stock);
            hash.fastPutIfAbsentAsync("status", status);
            hash.expireAsync(end);
            batch.execute();
        } catch (RuntimeException ex) {
            log.warn("Template cache fill failed, id={}, error={}", detail.getId(), ex.toString());
        }
    }

    public boolean isMissing(Long shopId, Long templateId) {
        try {
            // 同一个模板可能被错店查询，只有店铺也匹配时才允许拦截。
            return shopId.toString().equals(redis.getBucket(RedisKeyConstants.TEMPLATE_NULL + templateId).get());
        } catch (RuntimeException ex) {
            log.warn("Null cache read failed, id={}, error={}", templateId, ex.toString());
            return false;
        }
    }

    public void markMissing(Long shopId, Long templateId) {
        try {
            redis.<String>getBucket(RedisKeyConstants.TEMPLATE_NULL + templateId)
                    .set(shopId.toString(), Duration.ofMinutes(5));
        } catch (RuntimeException ex) {
            log.warn("Null cache write failed, id={}, error={}", templateId, ex.toString());
        }
    }

    public void clearMissing(Long templateId) {
        try {
            redis.getBucket(RedisKeyConstants.TEMPLATE_NULL + templateId).delete();
        } catch (RuntimeException ex) {
            log.warn("Null cache eviction failed, id={}, error={}", templateId, ex.toString());
        }
    }

    public void invalidate(Long templateId) {
        try {
            redis.getMap(key(templateId)).delete();
        } catch (RuntimeException ex) {
            log.warn("Template cache eviction failed, id={}, error={}", templateId, ex.toString());
        }
    }

    private String key(Long id) {
        return RedisKeyConstants.TEMPLATE_INFO + id;
    }
}
