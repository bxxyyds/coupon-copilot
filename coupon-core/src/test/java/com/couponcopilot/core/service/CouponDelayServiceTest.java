package com.couponcopilot.core.service;

import com.couponcopilot.common.exception.RemoteException;
import com.couponcopilot.core.config.RocketMqProperties;
import com.couponcopilot.core.dao.entity.CouponDelayTaskDO;
import com.couponcopilot.core.dao.mapper.CouponDelayTaskMapper;
import com.couponcopilot.core.job.CouponDelayScanJob;
import com.couponcopilot.core.mq.consumer.CouponDelayMessageHandler;
import com.couponcopilot.core.mq.model.CouponTemplateCloseEvent;
import com.couponcopilot.core.mq.model.UserCouponExpireEvent;
import com.couponcopilot.core.mq.producer.CouponTemplateCloseProducer;
import com.couponcopilot.core.mq.producer.UserCouponExpireProducer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CouponDelayServiceTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-17T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
    private final LocalDateTime now = LocalDateTime.now(clock);
    private final CouponDelayTaskMapper tasks = mock(CouponDelayTaskMapper.class);
    private final CouponTemplateCloseProducer templates = mock(CouponTemplateCloseProducer.class);
    private final UserCouponExpireProducer users = mock(UserCouponExpireProducer.class);
    private final CouponDelayMessageHandler handler = mock(CouponDelayMessageHandler.class);
    private final RocketMqProperties properties = new RocketMqProperties("local", "p", 3000,
            "redeem", "g", "delay", "dg", 259200);

    private CouponDelayService service(Clock time) {
        return new CouponDelayService(tasks, templates, users, handler, properties, time);
    }

    @Test
    void longTermTasksEnterWindowOnLaterDailyScan() {
        LocalDateTime end = now.plusDays(7);
        var template = new CouponDelayTaskDO("tpl-close", 11L, 0L, end);
        var user = CouponDelayTaskDO.user(12L, 8L, end);
        service(clock).dispatch(template);
        service(clock).dispatch(user);
        service(clock).dispatch(CouponDelayTaskDO.user(13L, 8L, now.plusDays(3)));
        verifyNoInteractions(tasks, templates, users);

        Clock later = Clock.offset(clock, Duration.ofDays(5));
        when(tasks.pending(now.plusDays(8).minusSeconds(5))).thenReturn(List.of(template, user));
        when(tasks.claim(any(), anyString())).thenReturn(1);
        when(tasks.sent(any(), anyString())).thenReturn(1);
        new CouponDelayScanJob(tasks, service(later), later).daily();
        long expected = clock.millis() + Duration.ofDays(7).toMillis();
        verify(templates).schedule(new CouponTemplateCloseEvent(11L, 0L), expected);
        verify(users).schedule(new UserCouponExpireEvent(12L, 8L), expected);
        verify(tasks, times(2)).sent(any(), anyString());
    }

    @Test
    void continuesLargeDailyWindowOnNextRecoveryTick() {
        var job = new CouponDelayScanJob(tasks, service(clock), clock);
        LocalDateTime until = now.plusDays(3).minusSeconds(5);
        var fullPage = java.util.Collections.nCopies(100, CouponDelayTaskDO.user(1L, 8L, now.plusDays(2)));
        when(tasks.pending(until)).thenReturn(fullPage);
        job.daily();
        verify(tasks, times(10)).pending(until);
        when(tasks.pending(until)).thenReturn(List.of());
        job.recover();
        verify(tasks, times(11)).pending(until);
        job.recover();
        verify(tasks).pending(now.plusMinutes(1));
    }

    @Test
    void noSecondSendWithoutClaim() {
        service(clock).dispatch(CouponDelayTaskDO.user(12L, 8L, now.plusMinutes(2)));
        verify(tasks).claim(any(), anyString());
        verifyNoInteractions(users);
    }

    @Test
    void failedSendLeavesTaskForNewClaim() {
        var task = CouponDelayTaskDO.user(12L, 8L, now.plusHours(2));
        when(tasks.claim(eq(task), anyString())).thenReturn(1);
        when(tasks.sent(eq(task), anyString())).thenReturn(1);
        doThrow(new RemoteException("timeout")).doNothing().when(users).schedule(any(), anyLong());
        service(clock).dispatch(task);
        verify(tasks, never()).sent(any(), anyString());
        when(tasks.pending(now.plusMinutes(1))).thenReturn(List.of(task));
        new CouponDelayScanJob(tasks, service(clock), clock).recover();
        ArgumentCaptor<String> tokens = ArgumentCaptor.forClass(String.class);
        verify(tasks, times(2)).claim(eq(task), tokens.capture());
        assertNotEquals(tokens.getAllValues().get(0), tokens.getValue());
        verify(tasks).sent(task, tokens.getValue());
    }

    @Test
    void overdueRunsThroughHandlerWithoutSendingPastTimestamp() {
        var task = CouponDelayTaskDO.user(12L, 8L, now.minusDays(1));
        when(tasks.claim(eq(task), anyString())).thenReturn(1);
        when(tasks.sent(eq(task), anyString())).thenReturn(1);
        service(clock).dispatch(task);
        verify(handler).expire("user_expire:12", new UserCouponExpireEvent(12L, 8L));
        verifyNoInteractions(users);
    }
}
