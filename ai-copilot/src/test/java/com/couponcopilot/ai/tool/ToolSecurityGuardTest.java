package com.couponcopilot.ai.tool;

import com.couponcopilot.ai.config.AiAgentProperties;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolSecurityGuardTest {

    private MockWebServer mockCoreServer;
    private OkHttpClient toolHttpClient;
    private ObjectMapper objectMapper;
    private CouponCoreClient couponCoreClient;
    private ListMerchantTemplatesTool merchantTool;
    private QueryMyCouponsTool myCouponsTool;
    private CalculateBestCouponTool calcTool;
    private ToolRegistry toolRegistry;

    @BeforeEach
    void setUp() throws Exception {
        mockCoreServer = new MockWebServer();
        mockCoreServer.start();
        toolHttpClient = new OkHttpClient.Builder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(2, TimeUnit.SECONDS)
                .build();
        objectMapper = new ObjectMapper();

        AiAgentProperties props = new AiAgentProperties();
        props.setCoreBaseUrl(mockCoreServer.url("/").toString());
        props.setToolTimeoutSeconds(2);
        couponCoreClient = new CouponCoreClient(toolHttpClient, props, objectMapper);

        merchantTool = new ListMerchantTemplatesTool(couponCoreClient, objectMapper);
        myCouponsTool = new QueryMyCouponsTool(couponCoreClient);
        calcTool = new CalculateBestCouponTool(couponCoreClient);
        toolRegistry = new ToolRegistry(List.of(merchantTool, myCouponsTool, calcTool));
    }

    @AfterEach
    void tearDown() throws Exception {
        toolHttpClient.dispatcher().executorService().shutdownNow();
        toolHttpClient.connectionPool().evictAll();
        mockCoreServer.shutdown();
    }

    @Test
    void shouldHardFilterToolsByRole() {
        Set<String> customerTools = extractToolNames(toolRegistry.listOpenAiToolDefinitions(UserRole.CUSTOMER));
        assertEquals(Set.of("query_my_coupons", "calculate_best_coupon"), customerTools);
        assertFalse(customerTools.contains("list_merchant_templates"));

        Set<String> merchantTools = extractToolNames(toolRegistry.listOpenAiToolDefinitions(UserRole.MERCHANT));
        assertEquals(Set.of("list_merchant_templates"), merchantTools);
        assertFalse(merchantTools.contains("query_my_coupons"));
        assertFalse(merchantTools.contains("calculate_best_coupon"));

        assertTrue(toolRegistry.listOpenAiToolDefinitions(null).isEmpty());
    }

    @Test
    void shouldIgnoreSpoofedShopIdAndUseServerContextForMerchantTool() throws Exception {
        mockCoreServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"code\":\"0\",\"data\":{\"total\":1,\"records\":[{\"shopId\":1001,\"name\":\"本店券\"}]}}"));

        ToolExecutionContext ctx = ToolExecutionContext.builder()
                .traceId("trace-spoof-merchant")
                .userInfo(UserInfo.builder().role(UserRole.MERCHANT).shopId(1001L).userId(2001L).build())
                .build();

        // 模拟大模型幻觉或 Prompt 注入伪造其他店铺 shopId=9999
        String result = merchantTool.execute(
                objectMapper.readTree("{\"shopId\":9999,\"userId\":8888,\"maxStock\":50}"), ctx);
        assertTrue(result.contains("本店券"));

        RecordedRequest req = mockCoreServer.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("1001", req.getHeader("X-Shop-Id"));
        assertEquals("2001", req.getHeader("X-User-Id"));
        assertEquals("MERCHANT", req.getHeader("X-Role"));
        assertFalse(req.getPath().contains("shopId=9999"));
        assertFalse(req.getPath().contains("userId=8888"));
        assertTrue(req.getPath().contains("maxStock=50"));
    }

    @Test
    void shouldIgnoreSpoofedUserIdAndUseServerContextForCustomerTool() throws Exception {
        mockCoreServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"code\":\"0\",\"data\":{\"total\":1,\"records\":[{\"userId\":3001}]}}"));

        ToolExecutionContext ctx = ToolExecutionContext.builder()
                .traceId("trace-spoof-customer")
                .userInfo(UserInfo.builder().role(UserRole.CUSTOMER).userId(3001L).build())
                .build();

        myCouponsTool.execute(objectMapper.readTree("{\"userId\":9999,\"status\":0}"), ctx);

        RecordedRequest req = mockCoreServer.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("3001", req.getHeader("X-User-Id"));
        assertEquals("CUSTOMER", req.getHeader("X-Role"));
        assertFalse(req.getPath().contains("userId=9999"));
    }

    @Test
    void shouldRejectWhenRequiredIdentityHeadersMissing() throws Exception {
        ToolExecutionContext missingShopCtx = ToolExecutionContext.builder()
                .traceId("trace-no-shop")
                .userInfo(UserInfo.builder().role(UserRole.MERCHANT).userId(2001L).build())
                .build();
        String merchantRes = merchantTool.execute(objectMapper.readTree("{}"), missingShopCtx);
        assertTrue(merchantRes.contains(AiErrorCode.AI_IDENTITY_INCOMPLETE.code()));

        ToolExecutionContext missingUserCtx = ToolExecutionContext.builder()
                .traceId("trace-no-user")
                .userInfo(UserInfo.builder().role(UserRole.CUSTOMER).build())
                .build();
        String customerRes = myCouponsTool.execute(objectMapper.readTree("{}"), missingUserCtx);
        assertTrue(customerRes.contains(AiErrorCode.AI_IDENTITY_INCOMPLETE.code()));

        String calcRes = calcTool.execute(
                objectMapper.readTree("{\"items\":[{\"goodsCode\":\"SKU-1\",\"unitPrice\":100,\"quantity\":1}]}"),
                missingUserCtx);
        assertTrue(calcRes.contains(AiErrorCode.AI_IDENTITY_INCOMPLETE.code()));
        assertEquals(0, mockCoreServer.getRequestCount());
    }

    @SuppressWarnings("unchecked")
    private static Set<String> extractToolNames(List<Map<String, Object>> defs) {
        return defs.stream()
                .map(m -> (Map<String, Object>) m.get("function"))
                .map(fn -> String.valueOf(fn.get("name")))
                .collect(Collectors.toSet());
    }
}
