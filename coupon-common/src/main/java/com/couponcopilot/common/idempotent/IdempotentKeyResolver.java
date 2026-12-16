package com.couponcopilot.common.idempotent;

import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.errorcode.BaseErrorCode;
import com.couponcopilot.common.exception.ClientException;
import com.couponcopilot.common.exception.ServiceException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

@RequiredArgsConstructor
public class IdempotentKeyResolver {
    public static final String HEADER = "X-Idempotent-Key";
    private static final Pattern VALID_KEY = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    private final ObjectMapper mapper;

    public record Key(String digest, String requestHash, boolean replayable) {
    }

    public Key resolve(Method method, UserRole role, Object[] arguments, String header) {
        UserContext.requireRole(role);
        Long userId = UserContext.requireUserId();
        if (userId <= 0) {
            throw new ClientException("用户ID必须为正数");
        }
        // C 端的 shopId 在请求体中，不能通过额外的店铺头绕过同一用户的防重。
        Long shopId = role == UserRole.MERCHANT ? UserContext.getShopId() : null;
        if (header != null && !VALID_KEY.matcher(header).matches()) {
            throw new ClientException(BaseErrorCode.INVALID_IDEMPOTENT_KEY);
        }
        String hash;
        try {
            // 对已绑定的 DTO 摘要，避免原始 JSON 字段顺序及排版影响重试。
            hash = sha256(mapper.writeValueAsBytes(arguments));
        } catch (JsonProcessingException ex) {
            throw new ServiceException("无法计算请求摘要");
        }
        String scope = method.getDeclaringClass().getName() + "#" + method.getName()
                + "|" + role + "|" + userId + "|" + shopId;
        String token = header == null ? "body:" + hash : "key:" + header;
        return new Key(sha256((scope + "|" + token).getBytes(StandardCharsets.UTF_8)), hash, header != null);
    }

    private String sha256(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
