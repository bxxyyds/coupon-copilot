package com.couponcopilot.core.cache;

import com.couponcopilot.core.dao.mapper.CouponTemplateMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBloomFilter;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;
import org.springframework.util.ConcurrentLruCache;

import java.util.List;

import static com.couponcopilot.core.cache.RedisKeyConstants.TEMPLATE_BLOOM;

@Slf4j
@Component
@RequiredArgsConstructor
public class CouponTemplateBloomFilter {
    private static final int PAGE_SIZE = 500;
    private final RedissonClient redis;
    private final CouponTemplateMapper mapper;

    // 仅记录本进程已完整加载的店铺，限制随机 shopId 占用的内存。淘汰后可再次加载。
    private volatile ConcurrentLruCache<Long, Boolean> ready;

    public boolean definitelyAbsent(Long shopId, Long templateId) {
        try {
            ConcurrentLruCache<Long, Boolean> shops = ensureInitialized();
            shops.get(shopId);
            boolean present = filter().contains(templateId.toString());
            // 查询期间如果 Redis 丢失任一键或有录入失败，不能采用旧的否定结果。
            return !present && shops == ready && filterKeysPresent();
        } catch (RuntimeException ex) {
            ready = null;
            log.warn("Bloom check failed, falling back to DB, shopId={}, error={}", shopId, ex.toString());
            return false;
        }
    }

    public void register(Long shopId, Long templateId) {
        try {
            ensureInitialized().get(shopId);
            filter().add(templateId.toString());
        } catch (RuntimeException ex) {
            // 下一次查券重新读取历史 ID，避免误拦已经提交的模板。
            ready = null;
            log.warn("Bloom registration failed, id={}, error={}", templateId, ex.toString());
        }
    }

    private ConcurrentLruCache<Long, Boolean> ensureInitialized() {
        ConcurrentLruCache<Long, Boolean> current = ready;
        if (current != null && filterKeysPresent()) {
            return current;
        }
        return initialize();
    }

    private synchronized ConcurrentLruCache<Long, Boolean> initialize() {
        if (ready == null || !filterKeysPresent()) {
            ready = null;
            RBloomFilter<String> bloom = filter();
            bloom.tryInit(100_000L, 0.01);
            // 空店铺也需要位图。非数字占位值不会与真实模板 ID 相同。
            bloom.add("initialized");
            ready = new ConcurrentLruCache<>(4096, this::loadShop);
        }
        return ready;
    }

    private Boolean loadShop(Long shopId) {
        RBloomFilter<String> bloom = filter();
        long cursor = 0;
        while (true) {
            List<Long> ids = mapper.selectTemplateIds(shopId, cursor, PAGE_SIZE);
            if (!ids.isEmpty()) {
                bloom.add(ids.stream().map(String::valueOf).toList());
            }
            if (ids.size() < PAGE_SIZE) {
                return true;
            }
            cursor = ids.get(ids.size() - 1);
        }
    }

    private boolean filterKeysPresent() {
        // Redisson 4.0.0 将参数和位图分开存储。缺任一键时 contains 的否定结果都不可信。
        return redis.getKeys().countExists(TEMPLATE_BLOOM, "{" + TEMPLATE_BLOOM + "}:config") == 2;
    }

    private RBloomFilter<String> filter() {
        return redis.getBloomFilter(TEMPLATE_BLOOM);
    }
}
