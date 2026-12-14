package com.couponcopilot.ai.tool;

import com.couponcopilot.ai.config.AiAgentProperties;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReadOnlyToolsTest {

    private MockWebServer mockCoreServer;
    private OkHttpClient toolHttpClient;
    private ObjectMapper objectMapper;
    private CouponCoreClient couponCoreClient;

    @BeforeEach
    void setUp() throws Exception {
        mockCoreServer = new MockWebServer();
        mockCoreServer.start();
        toolHttpClient = new OkHttpClient.Builder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(2, TimeUnit.SECONDS)
                .writeTimeout(2, TimeUnit.SECONDS)
                .build();
        objectMapper = new ObjectMapper();

        AiAgentProperties props = new AiAgentProperties();
        props.setCoreBaseUrl(mockCoreServer.url("/").toString());
        props.setToolTimeoutSeconds(2);
        couponCoreClient = new CouponCoreClient(toolHttpClient, props, objectMapper);
    }

    @AfterEach
    void tearDown() throws Exception {
        toolHttpClient.dispatcher().executorService().shutdownNow();
        toolHttpClient.connectionPool().evictAll();
        mockCoreServer.shutdown();
    }

    @Test
    void shouldCallListMerchantTemplatesWithClampedSizeAndContextHeaders() throws Exception {
        mockCoreServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"code\":\"0\",\"data\":{\"total\":1,\"records\":[{\"name\":\"满200减30\",\"stock\":5}]}}"));

        ListMerchantTemplatesTool tool = new ListMerchantTemplatesTool(couponCoreClient, objectMapper);
        JsonNode args = objectMapper.readTree("{\"maxStock\":100,\"status\":0,\"size\":999}");
        ToolExecutionContext ctx = ToolExecutionContext.builder()
                .traceId("trace-tool-1")
                .userInfo(UserInfo.builder().role(UserRole.MERCHANT).shopId(1001L).userId(2001L).build())
                .build();

        String result = tool.execute(args, ctx);
        assertTrue(result.contains("满200减30"));

        RecordedRequest req = mockCoreServer.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("GET", req.getMethod());
        assertTrue(req.getPath().startsWith("/api/coupon/admin/template/page?"));
        assertTrue(req.getPath().contains("maxStock=100"));
        assertTrue(req.getPath().contains("status=0"));
        assertTrue(req.getPath().contains("size=20"));
        assertEquals("MERCHANT", req.getHeader("X-Role"));
        assertEquals("1001", req.getHeader("X-Shop-Id"));
        assertEquals("2001", req.getHeader("X-User-Id"));
        assertEquals("trace-tool-1", req.getHeader("X-Trace-Id"));
    }

    @Test
    void shouldCallQueryMyCouponsWithCustomerHeaders() throws Exception {
        mockCoreServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"code\":\"0\",\"data\":{\"total\":1,\"records\":[{\"couponName\":\"85折券\"}]}}"));

        QueryMyCouponsTool tool = new QueryMyCouponsTool(couponCoreClient);
        JsonNode args = objectMapper.readTree("{\"status\":0}");
        ToolExecutionContext ctx = ToolExecutionContext.builder()
                .traceId("trace-tool-2")
                .userInfo(UserInfo.builder().role(UserRole.CUSTOMER).userId(3001L).build())
                .build();

        String result = tool.execute(args, ctx);
        assertTrue(result.contains("85折券"));

        RecordedRequest req = mockCoreServer.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("GET", req.getMethod());
        assertTrue(req.getPath().startsWith("/api/coupon/user-coupons?"));
        assertTrue(req.getPath().contains("status=0"));
        assertEquals("CUSTOMER", req.getHeader("X-Role"));
        assertEquals("3001", req.getHeader("X-User-Id"));
    }

    @Test
    void shouldCallCalculateBestCouponAndValidateItems() throws Exception {
        CalculateBestCouponTool tool = new CalculateBestCouponTool(couponCoreClient);
        ToolExecutionContext ctx = ToolExecutionContext.builder()
                .traceId("trace-tool-3")
                .userInfo(UserInfo.builder().role(UserRole.CUSTOMER).userId(3001L).build())
                .build();

        // 缺少 items 时直接返回结构化校验错误，不发 HTTP 请求
        String invalidResult = tool.execute(objectMapper.readTree("{}"), ctx);
        assertTrue(invalidResult.contains("A000001"));
        assertEquals(0, mockCoreServer.getRequestCount());

        mockCoreServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"code\":\"0\",\"data\":{\"orderTotalAmount\":300.00,\"available\":[]}}"));

        JsonNode validArgs = objectMapper.readTree(
                "{\"shopId\":1001,\"items\":[{\"goodsCode\":\"SKU-001\",\"unitPrice\":150.00,\"quantity\":2}]}");
        String result = tool.execute(validArgs, ctx);
        assertTrue(result.contains("300.00"));

        RecordedRequest req = mockCoreServer.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("POST", req.getMethod());
        assertEquals("/api/coupon/settlement/calculate", req.getPath());
        JsonNode body = objectMapper.readTree(req.getBody().readUtf8());
        assertEquals(1001L, body.get("shopId").asLong());
        assertEquals("SKU-001", body.get("items").get(0).get("goodsCode").asText());
    }

    @Test
    void shouldReturnStructuredTimeoutErrorWhenCoreSlow() throws Exception {
        mockCoreServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeadersDelay(3, TimeUnit.SECONDS)
                .setBody("{\"code\":\"0\"}"));

        ListMerchantTemplatesTool tool = new ListMerchantTemplatesTool(couponCoreClient, objectMapper);
        ToolExecutionContext ctx = ToolExecutionContext.builder()
                .traceId("trace-timeout")
                .userInfo(UserInfo.builder().role(UserRole.MERCHANT).shopId(1001L).build())
                .build();

        String result = tool.execute(objectMapper.readTree("{}"), ctx);
        assertTrue(result.contains("C000106"));
        assertTrue(result.contains("超时"));
    }
}
