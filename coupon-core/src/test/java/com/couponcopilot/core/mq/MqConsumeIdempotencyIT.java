package com.couponcopilot.core.mq;

import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.cache.CouponRedeemCache;
import com.couponcopilot.core.cache.RedisKeyConstants;
import com.couponcopilot.core.cache.RedisMqConsumeIdempotentStore;
import com.couponcopilot.core.dto.req.CouponRedeemReq;
import com.couponcopilot.core.dto.req.CouponTemplateCreateReq;
import com.couponcopilot.core.dto.resp.CouponRedeemResp;
import com.couponcopilot.core.mq.consumer.CouponRedeemMessageHandler;
import com.couponcopilot.core.mq.model.CouponRedeemEvent;
import com.couponcopilot.core.mq.producer.CouponRedeemProducer;
import com.couponcopilot.core.service.CouponCustomerService;
import com.couponcopilot.core.service.CouponRedeemPersistenceService;
import com.couponcopilot.core.service.CouponTemplateService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.couponcopilot.common.idempotent.MqConsumeIdempotentStore.State.*;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 仅在本地测试库显式执行。真实建券、发消息、消费，保留新建数据用于核查。 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(properties = {
        "coupon.rocketmq.delay-scan-enabled=false",
        "coupon.rocketmq.enabled=true", "coupon.rocketmq.consumer-enabled=true",
        "coupon.rocketmq.redeem-topic=cc-redeem-idem-test-topic",
        "coupon.rocketmq.consumer-group=cc-redeem-idem-test-group",
        "coupon.rocketmq.producer-group=cc-redeem-idem-test-producer"
})
class MqConsumeIdempotencyIT {
    private static final long SHOP = 9340001L;
    private static final long USER = 93400001L;
    @Autowired CouponTemplateService templates;
    @Autowired CouponCustomerService customers;
    @Autowired CouponRedeemProducer producer;
    @Autowired RedissonClient redis;
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate transaction;
    @Autowired CouponRedeemMessageHandler handler;
    @MockitoSpyBean CouponRedeemCache cache;
    @MockitoSpyBean RedisMqConsumeIdempotentStore store;
    @MockitoSpyBean CouponRedeemPersistenceService persistence;

    @Test
    void rejectsOuterTransactionBeforeRedisReservation() {
        CouponRedeemEvent event = CouponRedeemProducerTest.event();
        String key = "redeem:test-" + UUID.randomUUID();
        assertThrows(ServiceException.class, () ->
                transaction.executeWithoutResult(status -> handler.consume(key, event)));
        verify(store).acquire(eq(key), anyString());
        verify(persistence, never()).save(event);
        assertFalse(redis.getBucket(RedisKeyConstants.MQ_STATE + key).isExists());
        assertFalse(redis.getBucket(RedisKeyConstants.MQ_OWNER + key).isExists());
    }

    @Test
    void replaysAndExpiredMarker() throws InterruptedException {
        long template = create();
        // 在消费者线程采样，再由测试线程断言。保留真实 Redis 和数据库调用。
        List<String> phases = new CopyOnWriteArrayList<>();
        // 消费组重启后可能先收到其他测试券的历史重试，只核查当前业务键。
        doAnswer(call -> {
            phases.add(call.getArgument(0, String.class) + "/acquire:" + TransactionSynchronizationManager.isActualTransactionActive());
            return call.callRealMethod();
        }).when(store).acquire(anyString(), anyString());
        doAnswer(call -> {
            phases.add("redeem:" + call.getArgument(2) + "/cache:" + TransactionSynchronizationManager.isActualTransactionActive());
            return call.callRealMethod();
        }).when(cache).complete(eq(template), eq(USER), anyLong());
        doAnswer(call -> {
            phases.add(call.getArgument(0, String.class) + "/done:" + TransactionSynchronizationManager.isActualTransactionActive());
            return call.callRealMethod();
        }).when(store).complete(anyString(), anyString());
        String key = redeem(template);
        RBucket<String> state = redis.getBucket(RedisKeyConstants.MQ_STATE + key);
        awaitDone(state);
        List<String> current = phases.stream().filter(phase -> phase.startsWith(key + "/"))
                .map(phase -> phase.substring(key.length() + 1)).toList();
        assertEquals(List.of("acquire:false", "cache:false", "done:false"), current);
        System.out.println("STEP35 redis transaction active " + current);
        ArgumentCaptor<CouponRedeemEvent> saved = ArgumentCaptor.forClass(CouponRedeemEvent.class);
        verify(persistence, atLeastOnce()).save(saved.capture());
        List<CouponRedeemEvent> matching = saved.getAllValues().stream()
                .filter(item -> key.equals("redeem:" + item.msgId())).toList();
        assertEquals(1, matching.size());
        CouponRedeemEvent event = matching.get(0);
        // 等三次 Lua 实际返回 DONE 再删除状态键，避免与最后一次重投竞争。
        CountDownLatch skipped = new CountDownLatch(3);
        doAnswer(call -> {
            Object result = call.callRealMethod();
            if (result == DONE) skipped.countDown();
            return result;
        }).when(store).acquire(eq(key), anyString());
        for (int i = 0; i < 3; i++) {
            producer.send(event);
        }
        assertTrue(skipped.await(20, TimeUnit.SECONDS));
        verify(persistence, times(1)).save(event);
        checkIssued(template, 1, 1);
        System.out.printf("STEP34 %s template=%d deliveries=4 saves=1 ttlMs=%d%n",
                key, template, state.remainTimeToLive());

        // 模拟完成键过期。数据库主键兜底，重投不再扣库存。
        assertTrue(state.delete());
        producer.send(event);
        awaitDone(state);
        verify(persistence, times(2)).save(event);
        checkIssued(template, 1, 1);
    }

    @Test
    void rollbackReleasesMarkerAndBrokerRetries() {
        long template = create();
        // 只修改本测试刚建的模板。让第一次消费在插券后扣库存失败，验证真实事务回滚。
        setStock(template, 0);
        String key;
        try {
            key = redeem(template);
            verify(store, timeout(20000)).release(eq(key), anyString());
            await().atMost(Duration.ofSeconds(3)).until(() ->
                    !redis.getBucket(RedisKeyConstants.MQ_STATE + key).isExists()
                    && !redis.getBucket(RedisKeyConstants.MQ_OWNER + key).isExists());
            checkIssued(template, 0, 0);
            System.out.printf("STEP34 %s template=%d rollback=ok released=true%n", key, template);
        } finally {
            setStock(template, 2);
        }
        awaitDone(redis.getBucket(RedisKeyConstants.MQ_STATE + key));
        verify(store, atLeast(2)).acquire(eq(key), anyString());
        checkIssued(template, 1, 1);
        System.out.printf("STEP34 %s retry=ok%n", key);
    }

    @Test
    void oldOwnerCannotFinishOrClearNewReservation() {
        String key = "redeem:test-" + UUID.randomUUID();
        RBucket<String> state = redis.getBucket(RedisKeyConstants.MQ_STATE + key);
        assertEquals(ACQUIRED, store.acquire(key, "old"));
        assertEquals("0", state.get());
        assertEquals(BUSY, store.acquire(key, "new"));
        state.delete();
        assertEquals(ACQUIRED, store.acquire(key, "new"));
        store.release(key, "old");
        assertThrows(ServiceException.class, () -> store.complete(key, "old"));
        assertEquals("0", state.get());
        store.complete(key, "new");
        store.release(key, "new");
        assertEquals(DONE, store.acquire(key, "later"));
    }

    private long create() {
        CouponTemplateCreateReq req = new CouponTemplateCreateReq();
        req.setName("step34-" + UUID.randomUUID().toString().substring(0, 8));
        req.setSource(0);
        req.setTarget(1);
        req.setType(1);
        req.setStock(2);
        req.setValidStartTime(LocalDateTime.now().minusHours(1));
        req.setValidEndTime(LocalDateTime.now().plusDays(1));
        req.setReceiveRule("{\"limitPerPerson\":1}");
        req.setConsumeRule("{\"termsOfUse\":200,\"maximumDiscountAmount\":30}");
        UserContext.set(UserInfo.builder().userId(USER).shopId(SHOP).role(UserRole.MERCHANT).build());
        try {
            return templates.createTemplate(req).getId();
        } finally {
            UserContext.clear();
        }
    }

    private String redeem(long template) {
        CouponRedeemReq req = new CouponRedeemReq();
        req.setShopId(SHOP);
        req.setTemplateId(template);
        UserContext.set(UserInfo.builder().userId(USER).role(UserRole.CUSTOMER).build());
        try {
            CouponRedeemResp receipt = customers.redeemCoupon(req);
            assertEquals(CouponRedeemResp.Status.ACCEPTED, receipt.status());
            return "redeem:" + receipt.msgId();
        } finally {
            UserContext.clear();
        }
    }

    private void awaitDone(RBucket<String> state) {
        await().atMost(Duration.ofSeconds(60)).until(() -> "1".equals(state.get()));
        long ttl = state.remainTimeToLive();
        assertTrue(ttl > 540000 && ttl <= 600000);
    }

    private void setStock(long template, int stock) {
        assertEquals(1, db.update("UPDATE t_coupon_template SET stock=? WHERE shop_id=? AND id=?",
                stock, SHOP, template));
    }

    private void checkIssued(long template, int expectedIssued, int expectedStock) {
        assertEquals(expectedIssued, db.queryForObject(
                "SELECT COUNT(*) FROM t_user_coupon WHERE user_id=? AND coupon_template_id=?",
                Integer.class, USER, template));
        assertEquals(expectedStock, db.queryForObject(
                "SELECT stock FROM t_coupon_template WHERE shop_id=? AND id=?",
                Integer.class, SHOP, template));
        assertEquals("1", redis.getMap(RedisKeyConstants.TEMPLATE_INFO + template).get("stock"));
    }
}
