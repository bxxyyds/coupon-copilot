package com.couponcopilot.ai.tool;

import com.couponcopilot.ai.config.AiAgentProperties;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.errorcode.BaseErrorCode;
import com.couponcopilot.common.web.TraceIdFilter;
import com.couponcopilot.common.web.UserContextInterceptor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 调用下游 coupon-core 业务接口的轻量 HTTP 客户端（5s 超时 + 身份/TraceId 透传）。
 */
@Slf4j
@Component
public class CouponCoreClient {

    public static final String HEADER_IDEMPOTENT_KEY = "X-Idempotent-Key";
    private static final MediaType JSON_MEDIA_TYPE = MediaType.get("application/json; charset=utf-8");

    private final OkHttpClient toolOkHttpClient;
    private final AiAgentProperties agentProperties;
    private final ObjectMapper objectMapper;

    public CouponCoreClient(@Qualifier("toolOkHttpClient") OkHttpClient toolOkHttpClient,
                            AiAgentProperties agentProperties,
                            ObjectMapper objectMapper) {
        this.toolOkHttpClient = toolOkHttpClient;
        this.agentProperties = agentProperties;
        this.objectMapper = objectMapper;
    }

    public String get(String path, Map<String, String> queryParams, ToolExecutionContext context) {
        String baseUrl = agentProperties.resolveCoreUrl(path);
        HttpUrl parsed = HttpUrl.parse(baseUrl);
        if (parsed == null) {
            return buildErrorJson(BaseErrorCode.REMOTE_ERROR.code(), "非法的 coupon-core 地址配置: " + baseUrl);
        }
        HttpUrl.Builder urlBuilder = parsed.newBuilder();
        if (queryParams != null) {
            for (Map.Entry<String, String> entry : queryParams.entrySet()) {
                if (StringUtils.hasText(entry.getValue())) {
                    urlBuilder.addQueryParameter(entry.getKey(), entry.getValue());
                }
            }
        }

        Request.Builder reqBuilder = new Request.Builder()
                .url(urlBuilder.build())
                .get();
        attachContextHeaders(reqBuilder, context);
        return executeRequest(reqBuilder.build(), path);
    }

    public String post(String path, Object bodyObj, ToolExecutionContext context) {
        String url = agentProperties.resolveCoreUrl(path);
        String bodyJson;
        try {
            bodyJson = objectMapper.writeValueAsString(bodyObj);
        } catch (JsonProcessingException ex) {
            return buildErrorJson(BaseErrorCode.CLIENT_ERROR.code(), "工具请求参数序列化失败");
        }

        Request.Builder reqBuilder = new Request.Builder()
                .url(url)
                .post(RequestBody.create(bodyJson, JSON_MEDIA_TYPE));
        attachContextHeaders(reqBuilder, context);
        return executeRequest(reqBuilder.build(), path);
    }

    private String executeRequest(Request request, String path) {
        try (Response response = toolOkHttpClient.newCall(request).execute()) {
            String respBody = response.body() != null ? response.body().string() : "";
            if (response.isSuccessful() && StringUtils.hasText(respBody)) {
                return respBody;
            }
            log.warn("coupon-core call non-2xx: path={}, status={}", path, response.code());
            return buildErrorJson(BaseErrorCode.REMOTE_ERROR.code(),
                    "下游卡券服务返回 HTTP " + response.code());
        } catch (InterruptedIOException ex) {
            log.warn("coupon-core call timed out: path={}", path);
            return buildErrorJson(AiErrorCode.AI_TOOL_TIMEOUT.code(),
                    "调用卡券核心服务超时（超过 " + agentProperties.getToolTimeoutSeconds() + " 秒）");
        } catch (IOException ex) {
            log.warn("coupon-core call failed: path={}, reason={}", path, ex.getMessage());
            return buildErrorJson(BaseErrorCode.REMOTE_ERROR.code(),
                    "无法连接卡券核心服务，请确认 coupon-core 已启动");
        }
    }

    private static void attachContextHeaders(Request.Builder builder, ToolExecutionContext context) {
        if (context == null) {
            return;
        }
        if (StringUtils.hasText(context.getTraceId())) {
            builder.addHeader(TraceIdFilter.TRACE_ID_HEADER, context.getTraceId());
        }
        if (StringUtils.hasText(context.getIdempotentKey())) {
            builder.addHeader(HEADER_IDEMPOTENT_KEY, context.getIdempotentKey());
        }
        UserInfo userInfo = context.getUserInfo();
        if (userInfo != null) {
            if (userInfo.getRole() != null) {
                builder.addHeader(UserContextInterceptor.HEADER_ROLE, userInfo.getRole().name());
            }
            if (userInfo.getUserId() != null) {
                builder.addHeader(UserContextInterceptor.HEADER_USER_ID, String.valueOf(userInfo.getUserId()));
            }
            if (userInfo.getShopId() != null) {
                builder.addHeader(UserContextInterceptor.HEADER_SHOP_ID, String.valueOf(userInfo.getShopId()));
            }
        }
    }

    private String buildErrorJson(String code, String message) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", code);
        map.put("message", message);
        try {
            return objectMapper.writeValueAsString(map);
        } catch (JsonProcessingException ex) {
            return "{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}";
        }
    }
}
