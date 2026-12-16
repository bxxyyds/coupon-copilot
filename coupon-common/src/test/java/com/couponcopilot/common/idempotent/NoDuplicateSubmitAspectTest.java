package com.couponcopilot.common.idempotent;

import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.errorcode.BaseErrorCode;
import com.couponcopilot.common.exception.ClientException;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.common.result.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NoDuplicateSubmitAspectTest {
    private final IdempotentStore store = mock(IdempotentStore.class);
    private final IdempotentStore.Lease lease = mock(IdempotentStore.Lease.class);
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final Endpoint target = new Endpoint();
    private Endpoint proxy;
    private IdempotentResult saved;

    record Receipt(String id) {}

    static class Endpoint {
        int writes;

        @NoDuplicateSubmit(UserRole.CUSTOMER)
        public Result<Receipt> issue(int amount) {
            if (amount < 1) {
                throw new ClientException("invalid");
            }
            writes++;
            return Result.success(new Receipt("2133191398135586818"));
        }

        @NoDuplicateSubmit(UserRole.CUSTOMER)
        public Result<Void> terminate() {
            writes++;
            return Result.success();
        }
    }

    @BeforeEach
    void setUp() {
        UserContext.set(new UserInfo(101L, null, UserRole.CUSTOMER));
        request.addHeader(IdempotentKeyResolver.HEADER, "same-operation");
        when(store.tryAcquire(anyString(), anyBoolean())).thenReturn(lease);
        when(store.find(anyString())).thenAnswer(call -> saved);
        doAnswer(call -> {
            saved = call.getArgument(1);
            return null;
        }).when(store).save(anyString(), any());
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.addAspect(new NoDuplicateSubmitAspect(store, new ObjectMapper(), request));
        proxy = factory.getProxy();
    }

    @AfterEach
    void cleanUp() {
        UserContext.clear();
        MDC.remove(Result.TRACE_ID_MDC_KEY);
    }

    @Test
    void replaysTypedDataWithCurrentTrace() {
        MDC.put(Result.TRACE_ID_MDC_KEY, "first");
        Result<Receipt> first = proxy.issue(1);
        MDC.put(Result.TRACE_ID_MDC_KEY, "second");
        Result<Receipt> replay = proxy.issue(1);
        assertEquals(first.getData(), replay.getData());
        assertEquals("second", replay.getTraceId());
        assertEquals(1, target.writes);
        verify(lease).close();
    }

    @Test
    void replaysVoidWithoutRepeatingWrite() {
        proxy.terminate();
        assertNull(proxy.terminate().getData());
        assertEquals(1, target.writes);
    }

    @Test
    void checksResultAgainAfterWaiting() {
        proxy.issue(1);
        when(store.find(anyString())).thenReturn(null, saved);
        assertEquals("2133191398135586818", proxy.issue(1).getData().id());
        assertEquals(1, target.writes);
        verify(lease, times(2)).close();
    }

    @Test
    void rejectsChangedArgumentsAndWrongRole() {
        proxy.issue(1);
        ClientException conflict = assertThrows(ClientException.class, () -> proxy.issue(2));
        assertEquals(BaseErrorCode.IDEMPOTENT_KEY_CONFLICT.code(), conflict.getErrorCode());
        UserContext.set(new UserInfo(101L, 1L, UserRole.MERCHANT));
        assertThrows(ClientException.class, () -> proxy.issue(1));
        assertEquals(1, target.writes);
    }

    @Test
    void releasesLockAndDoesNotCacheFailure() {
        assertThrows(ClientException.class, () -> proxy.issue(0));
        verify(lease).close();
        assertNull(saved);
        assertTrue(proxy.issue(1).isSuccess());
    }

    @Test
    void failsClosedIfStillBusy() {
        when(store.tryAcquire(anyString(), eq(true))).thenReturn(null);
        ServiceException error = assertThrows(ServiceException.class, () -> proxy.issue(1));
        assertEquals(BaseErrorCode.SUBMIT_IN_PROGRESS.code(), error.getErrorCode());
        assertEquals(0, target.writes);
    }

    @Test
    void legacyRequestsOnlyUseNonBlockingLock() {
        request.removeHeader(IdempotentKeyResolver.HEADER);
        proxy.issue(1);
        proxy.issue(1);
        assertEquals(2, target.writes);
        verify(store, times(2)).tryAcquire(anyString(), eq(false));
        verify(store, never()).find(anyString());
        verify(store, never()).save(anyString(), any());
    }

    @Test
    void reportsUncertainStateOnCacheSaveFailure() {
        doThrow(new ServiceException("offline")).when(store).save(anyString(), any());
        ServiceException error = assertThrows(ServiceException.class, () -> proxy.issue(1));
        assertEquals(BaseErrorCode.SUBMIT_RESULT_UNKNOWN.code(), error.getErrorCode());
        assertEquals(1, target.writes);
        verify(lease).close();
    }
}
