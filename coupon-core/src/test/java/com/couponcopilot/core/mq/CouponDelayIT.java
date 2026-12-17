package com.couponcopilot.core.mq;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.exception.RemoteException;
import com.couponcopilot.common.idempotent.MqConsumeIdempotentStore;
import com.couponcopilot.core.cache.RedisKeyConstants;
import com.couponcopilot.core.cache.RedisMqConsumeIdempotentStore;
import com.couponcopilot.core.dao.mapper.CouponDelayTaskMapper;
import com.couponcopilot.core.dto.req.CouponRedeemReq;
import com.couponcopilot.core.dto.req.CouponTemplateCreateReq;
import com.couponcopilot.core.dto.resp.CouponRedeemResp;
import com.couponcopilot.core.job.CouponDelayScanJob;
import com.couponcopilot.core.mq.model.CouponTemplateCloseEvent;
import com.couponcopilot.core.mq.producer.CouponTemplateCloseProducer;
import com.couponcopilot.core.service.CouponCustomerService;
import com.couponcopilot.core.service.CouponDelayService;
import com.couponcopilot.core.service.CouponTemplateService;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 仅在独立本地环境使用。把定时窗口缩为 20 秒，仍保留 5 秒安全余量。 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(properties = {
        "coupon.rocketmq.enabled=true", "coupon.rocketmq.consumer-enabled=true",
        "coupon.rocketmq.delay-scan-enabled=false", "coupon.rocketmq.delay-window-seconds=20",
        "coupon.rocketmq.redeem-topic=cc-delay-it-redeem-topic",
        "coupon.rocketmq.consumer-group=cc-delay-it-redeem-group",
        "coupon.rocketmq.producer-group=cc-delay-it-producer",
        "coupon.rocketmq.delay-topic=cc-delay-it-timer-topic",
        "coupon.rocketmq.delay-consumer-group=cc-delay-it-timer-group"
})
class CouponDelayIT {
    private static final long SHOP = 9360002L;
    private static final long USER = 93600002L;
    @Autowired CouponTemplateService templates;
    @Autowired CouponCustomerService customers;
    @Autowired CouponDelayTaskMapper tasks;
    @Autowired CouponDelayService service;
    @Autowired JdbcTemplate db;
    @Autowired Clock clock;
    @Autowired RedissonClient redis;
    @MockitoSpyBean CouponTemplateCloseProducer producer;
    @MockitoSpyBean RedisMqConsumeIdempotentStore store;

    @Test
    void scanAfterWindowOpensAndRecoverFailedSend() throws InterruptedException {
        LocalDateTime end = LocalDateTime.now(clock).plusSeconds(23).withNano(0);
        long template = create(end);
        long coupon = redeem(template);
        await().atMost(Duration.ofSeconds(12)).until(() -> taskState(coupon).equals("PENDING"));
        assertEquals("PENDING", taskState(template));
        assertEquals(0, templateStatus(template));
        assertEquals(0, userStatus(coupon));

        CouponDelayScanJob job = new CouponDelayScanJob(tasks, service, clock);
        await().atMost(Duration.ofSeconds(12)).until(() -> !end.isAfter(service.windowEnd()));
        var message = new CouponTemplateCloseEvent(template, SHOP);
        // 只对本模板首次发送注入异常，后续恢复走真实 Broker。
        doThrow(new RemoteException("simulated timeout")).doCallRealMethod()
                .when(producer).schedule(eq(message), anyLong());
        job.daily();
        assertEquals("SENDING", taskState(template));
        assertEquals("SENT", taskState(coupon));
        job.daily();
        verify(producer, times(1)).schedule(eq(message), anyLong());
        assertEquals(1, db.update("""
                UPDATE t_coupon_delay_task SET next_attempt_at = NOW()
                WHERE tag='tpl-close' AND business_id=? AND state='SENDING'
                """, template));
        job.recover();
        assertEquals("SENT", taskState(template));
        verify(producer, times(2)).schedule(eq(message), anyLong());
        assertTrue(LocalDateTime.now(clock).isBefore(end));
        assertEquals(0, templateStatus(template));
        assertEquals(0, userStatus(coupon));
        await().atMost(Duration.ofSeconds(45)).until(() -> templateStatus(template) == 1
                && userStatus(coupon) == 3 && done(message.key()) && done("user_expire:" + coupon));
        assertFalse(LocalDateTime.now(clock).isBefore(end));
        assertFalse(redis.getBucket(RedisKeyConstants.TEMPLATE_INFO + template).isExists());
        LocalDateTime closed = LocalDateTime.now(clock);

        CountDownLatch skipped = new CountDownLatch(1);
        doAnswer(call -> {
            Object result = call.callRealMethod();
            if (result == MqConsumeIdempotentStore.State.DONE) skipped.countDown();
            return result;
        }).when(store).acquire(eq(message.key()), anyString());
        producer.schedule(message, clock.millis() + 2000);
        assertTrue(skipped.await(20, TimeUnit.SECONDS));
        assertEquals(1, templateStatus(template));
        System.out.printf("STEP36 template=%d coupon=%d end=%s closed=%s duplicate=DONE%n",
                template, coupon, end, closed);
    }

    private boolean done(String key) {
        return "1".equals(redis.getBucket(RedisKeyConstants.MQ_STATE + key).get());
    }

    private String taskState(long id) {
        return db.queryForObject("SELECT COALESCE(MAX(state), '') FROM t_coupon_delay_task WHERE business_id=?",
                String.class, id);
    }

    private int templateStatus(long id) {
        return db.queryForObject("SELECT status FROM t_coupon_template WHERE shop_id=? AND id=?",
                Integer.class, SHOP, id);
    }

    private int userStatus(long id) {
        return db.queryForObject("SELECT status FROM t_user_coupon WHERE user_id=? AND id=?",
                Integer.class, USER, id);
    }

    private long create(LocalDateTime end) {
        CouponTemplateCreateReq req = new CouponTemplateCreateReq();
        req.setName("step36-" + IdWorker.getId());
        req.setSource(0);
        req.setTarget(1);
        req.setType(1);
        req.setStock(2);
        req.setValidStartTime(end.minusHours(1));
        req.setValidEndTime(end);
        req.setReceiveRule("{\"limitPerPerson\":1}");
        req.setConsumeRule("{\"termsOfUse\":200,\"maximumDiscountAmount\":30}");
        UserContext.set(UserInfo.builder().userId(USER).shopId(SHOP).role(UserRole.MERCHANT).build());
        try {
            return templates.createTemplate(req).getId();
        } finally {
            UserContext.clear();
        }
    }

    private long redeem(long template) {
        CouponRedeemReq req = new CouponRedeemReq();
        req.setShopId(SHOP);
        req.setTemplateId(template);
        UserContext.set(UserInfo.builder().userId(USER).role(UserRole.CUSTOMER).build());
        try {
            CouponRedeemResp receipt = customers.redeemCoupon(req);
            assertEquals(CouponRedeemResp.Status.ACCEPTED, receipt.status());
            return Long.parseLong(receipt.msgId());
        } finally {
            UserContext.clear();
        }
    }
}
