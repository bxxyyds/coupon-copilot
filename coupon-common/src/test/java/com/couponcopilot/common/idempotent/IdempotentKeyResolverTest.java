package com.couponcopilot.common.idempotent;

import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.exception.ClientException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IdempotentKeyResolverTest {
    private final IdempotentKeyResolver resolver = new IdempotentKeyResolver(new ObjectMapper());

    @AfterEach
    void clear() {
        UserContext.clear();
    }

    private IdempotentKeyResolver.Key key(String endpoint, int amount, String token) throws Exception {
        return resolver.resolve(Object.class.getMethod(endpoint), UserRole.MERCHANT, new Object[]{amount}, token);
    }

    @Test
    void isolatesUserShopAndEndpoint() throws Exception {
        UserContext.set(new UserInfo(7L, 1L, UserRole.MERCHANT));
        var first = key("hashCode", 1, "op");
        assertNotEquals(first.digest(), key("toString", 1, "op").digest());
        UserContext.set(new UserInfo(8L, 1L, UserRole.MERCHANT));
        assertNotEquals(first.digest(), key("hashCode", 1, "op").digest());
        UserContext.set(new UserInfo(7L, 2L, UserRole.MERCHANT));
        assertNotEquals(first.digest(), key("hashCode", 1, "op").digest());
    }

    @Test
    void separatesTokenFromArgumentFingerprint() throws Exception {
        UserContext.set(new UserInfo(7L, 1L, UserRole.MERCHANT));
        var first = key("hashCode", 1, "hitl-123");
        var changed = key("hashCode", 2, "hitl-123");
        assertEquals(first.digest(), changed.digest());
        assertNotEquals(first.requestHash(), changed.requestHash());
        assertNotEquals(key("hashCode", 1, null).digest(), key("hashCode", 2, null).digest());
    }

    @Test
    void rejectsInvalidTokensBeforeStorage() {
        UserContext.set(new UserInfo(7L, 1L, UserRole.MERCHANT));
        for (String invalid : new String[]{"", "a b", "a".repeat(129)}) {
            assertThrows(ClientException.class, () -> key("hashCode", 1, invalid));
        }
    }
}
