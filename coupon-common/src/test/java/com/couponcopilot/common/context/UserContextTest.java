package com.couponcopilot.common.context;

import com.couponcopilot.common.errorcode.BaseErrorCode;
import com.couponcopilot.common.exception.ClientException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UserContextTest {

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void shouldStoreReadAndClearUserInfo() {
        UserInfo info = UserInfo.builder()
                .role(UserRole.MERCHANT)
                .userId(9001L)
                .shopId(1001L)
                .build();
        UserContext.set(info);

        assertEquals(info, UserContext.get());
        assertEquals(9001L, UserContext.getUserId());
        assertEquals(1001L, UserContext.getShopId());
        assertEquals(UserRole.MERCHANT, UserContext.getRole());
        assertEquals(9001L, UserContext.requireUserId());
        assertEquals(1001L, UserContext.requireShopId());
        UserContext.requireRole(UserRole.MERCHANT);

        UserContext.clear();
        assertNull(UserContext.get());
        assertNull(UserContext.getUserId());
        assertNull(UserContext.getShopId());
        assertNull(UserContext.getRole());
    }

    @Test
    void shouldClearContextWhenSettingNull() {
        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        UserContext.set(null);

        assertNull(UserContext.get());
    }

    @Test
    void shouldThrowClientExceptionWhenRequiredFieldsMissingOrRoleMismatch() {
        ClientException missingUserEx = assertThrows(ClientException.class, UserContext::requireUserId);
        assertEquals(BaseErrorCode.CLIENT_ERROR.code(), missingUserEx.getErrorCode());

        ClientException missingShopEx = assertThrows(ClientException.class, UserContext::requireShopId);
        assertEquals(BaseErrorCode.CLIENT_ERROR.code(), missingShopEx.getErrorCode());

        ClientException emptyRoleEx = assertThrows(ClientException.class,
                () -> UserContext.requireRole(UserRole.CUSTOMER));
        assertEquals(BaseErrorCode.CLIENT_ERROR.code(), emptyRoleEx.getErrorCode());

        UserContext.set(UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build());
        ClientException noShopForCustomerEx = assertThrows(ClientException.class, UserContext::requireShopId);
        assertEquals(BaseErrorCode.CLIENT_ERROR.code(), noShopForCustomerEx.getErrorCode());

        ClientException wrongRoleEx = assertThrows(ClientException.class,
                () -> UserContext.requireRole(UserRole.MERCHANT));
        assertEquals(BaseErrorCode.CLIENT_ERROR.code(), wrongRoleEx.getErrorCode());
    }

    @Test
    void shouldIsolateContextAcrossThreads() throws InterruptedException {
        UserInfo mainInfo = UserInfo.builder().role(UserRole.MERCHANT).userId(9001L).shopId(1001L).build();
        UserContext.set(mainInfo);

        AtomicReference<UserInfo> initialWorkerView = new AtomicReference<>();
        AtomicReference<UserInfo> workerSetView = new AtomicReference<>();

        Thread worker = new Thread(() -> {
            try {
                initialWorkerView.set(UserContext.get());
                UserInfo customerInfo = UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build();
                UserContext.set(customerInfo);
                workerSetView.set(UserContext.get());
            } finally {
                UserContext.clear();
            }
        }, "user-context-isolation-test");

        worker.start();
        worker.join();

        assertNull(initialWorkerView.get());
        assertEquals(2001L, workerSetView.get().getUserId());
        assertEquals(UserRole.MERCHANT, UserContext.getRole());
        assertEquals(9001L, UserContext.getUserId());
        assertEquals(1001L, UserContext.getShopId());
    }
}
