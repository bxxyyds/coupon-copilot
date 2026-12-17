package com.couponcopilot.core.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.core.dao.entity.CouponTemplateDO;
import com.couponcopilot.core.dao.mapper.CouponTemplateMapper;
import com.couponcopilot.core.mq.model.CouponRedeemEvent;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** 显式运行，使用本地 MySQL 新模板。直接调用落库服务以验证绕过 Redis 后的最后一道保护。 */
@SpringBootTest(properties = "coupon.rocketmq.enabled=false")
@Import(CouponRedeemTransactionIT.SqlProbe.class)
class CouponRedeemTransactionIT {
    private static final long SHOP = 9350001L;
    private static final long USER = 93500001L;

    @Autowired CouponRedeemPersistenceService service;
    @Autowired CouponTemplateMapper templates;
    @Autowired TransactionTemplate transaction;
    @Autowired JdbcTemplate db;
    @Autowired SqlProbe probe;

    // 只在测试上下文中拦截真实 SQL，记录 Spring 事务状态和 JDBC 自动提交开关。
    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare",
            args = {Connection.class, Integer.class}))
    static class SqlProbe implements Interceptor {
        final List<String> statements = new CopyOnWriteArrayList<>();

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            StatementHandler handler = (StatementHandler) invocation.getTarget();
            String sql = handler.getBoundSql().getSql().stripLeading().toUpperCase(Locale.ROOT);
            Connection connection = (Connection) invocation.getArgs()[0];
            statements.add(sql.substring(0, 6) + ":" + TransactionSynchronizationManager.isActualTransactionActive()
                    + ":" + connection.getAutoCommit());
            return invocation.proceed();
        }
    }

    @Test
    void transactionEndsBeforeDuplicateLookup() {
        long id = create(2);
        CouponRedeemEvent first = event(id);
        probe.statements.clear();
        service.save(first);
        assertEquals(List.of("INSERT:true:false", "UPDATE:true:false", "INSERT:true:false"), probe.statements);
        service.save(first);
        assertEquals(List.of("INSERT:true:false", "UPDATE:true:false", "INSERT:true:false",
                "INSERT:true:false", "SELECT:false:true"), probe.statements);
        System.out.printf("STEP35 template=%d sql:active:autoCommit=%s%n", id, probe.statements);
        DuplicateKeyException conflict = assertThrows(DuplicateKeyException.class, () -> service.save(event(id)));
        assertTrue(conflict.getMostSpecificCause().getMessage().contains("uk_user_tpl_cnt"));
        check(id, 1, 1);
    }

    @Test
    void rollsBackInsertedRowWhenStockRunsOut() {
        long id = create(0);
        assertThrows(ServiceException.class, () -> service.save(event(id)));
        check(id, 0, 0);
    }

    @Test
    void refusesToJoinOuterTransaction() {
        long id = create(2);
        transaction.executeWithoutResult(status ->
                assertThrows(ServiceException.class, () -> service.save(event(id))));
        check(id, 0, 2);
    }

    @Test
    void concurrentDifferentMessageIdsCompeteForOneSequence() throws Exception {
        int workers = 8;
        long id = create(workers);
        CyclicBarrier gate = new CyclicBarrier(workers);
        AtomicInteger number = new AtomicInteger();
        ThreadPoolExecutor pool = new ThreadPoolExecutor(workers, workers, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(workers),
                task -> new Thread(task, "redeem-it-" + number.incrementAndGet()),
                new ThreadPoolExecutor.AbortPolicy());
        List<Future<Boolean>> results = new ArrayList<>();
        try {
            for (int i = 0; i < workers; i++) {
                CouponRedeemEvent message = event(id);
                results.add(pool.submit(() -> {
                    gate.await(10, TimeUnit.SECONDS);
                    try {
                        service.save(message);
                        return true;
                    } catch (DuplicateKeyException conflict) {
                        assertTrue(conflict.getMostSpecificCause().getMessage().contains("uk_user_tpl_cnt"));
                        return false;
                    }
                }));
            }
            int inserted = 0;
            for (Future<Boolean> result : results) {
                if (result.get(20, TimeUnit.SECONDS)) inserted++;
            }
            assertEquals(1, inserted);
            check(id, 1, workers - 1);
            System.out.printf("STEP35 template=%d inserted=%d conflicts=%d%n", id, inserted, workers - inserted);
        } finally {
            pool.shutdownNow();
        }
    }

    private long create(int stock) {
        LocalDateTime now = LocalDateTime.now();
        CouponTemplateDO template = CouponTemplateDO.builder()
                .shopId(SHOP).name("step35-" + IdWorker.getId()).source(0).target(1).type(1)
                .validStartTime(now.minusHours(1)).validEndTime(now.plusDays(1)).stock(stock)
                .receiveRule("{\"limitPerPerson\":1}")
                .consumeRule("{\"termsOfUse\":200,\"maximumDiscountAmount\":30}").status(0).build();
        assertEquals(1, templates.insert(template));
        return template.getId();
    }

    private CouponRedeemEvent event(long id) {
        LocalDateTime now = LocalDateTime.now();
        return new CouponRedeemEvent(IdWorker.getId(), USER, SHOP, id, 1, now, now.minusHours(1), now.plusDays(1));
    }

    private void check(long id, int issued, int stock) {
        assertEquals(issued, db.queryForObject(
                "SELECT COUNT(*) FROM t_user_coupon WHERE user_id=? AND coupon_template_id=?",
                Integer.class, USER, id));
        assertEquals(stock, db.queryForObject(
                "SELECT stock FROM t_coupon_template WHERE shop_id=? AND id=?", Integer.class, SHOP, id));
    }
}
