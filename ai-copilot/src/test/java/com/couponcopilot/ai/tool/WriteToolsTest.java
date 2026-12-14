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

import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WriteToolsTest {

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
    void shouldRequireConfirmationAndEnforceRoleWhitelistOnAllWriteTools() {
        CreateCouponTemplateTool createTool = new CreateCouponTemplateTool(couponCoreClient);
        IncreaseCouponStockTool increaseTool = new IncreaseCouponStockTool(couponCoreClient);
        TerminateCouponTemplateTool terminateTool = new TerminateCouponTemplateTool(couponCoreClient);
        RedeemCouponTool redeemTool = new RedeemCouponTool(couponCoreClient);

        assertTrue(createTool.requiresConfirmation());
        assertTrue(increaseTool.requiresConfirmation());
        assertTrue(terminateTool.requiresConfirmation());
        assertTrue(redeemTool.requiresConfirmation());

        assertEquals(Set.of(UserRole.MERCHANT), createTool.allowedRoles());
        assertEquals(Set.of(UserRole.MERCHANT), increaseTool.allowedRoles());
        assertEquals(Set.of(UserRole.MERCHANT), terminateTool.allowedRoles());
        assertEquals(Set.of(UserRole.CUSTOMER), redeemTool.allowedRoles());
    }

    @Test
    void shouldValidateArgumentsBeforeCreatingPendingAction() throws Exception {
        IncreaseCouponStockTool increaseTool = new IncreaseCouponStockTool(couponCoreClient);
        ToolExecutionContext merchantCtx = ToolExecutionContext.builder()
                .userInfo(UserInfo.builder().role(UserRole.MERCHANT).shopId(1001L).userId(2001L).build())
                .build();

        assertNotNull(increaseTool.validateArguments(objectMapper.readTree("{\"templateId\":123}"), merchantCtx));
        assertNotNull(increaseTool.validateArguments(objectMapper.readTree("{\"templateId\":123,\"delta\":0}"), merchantCtx));
        assertNull(increaseTool.validateArguments(objectMapper.readTree("{\"templateId\":123,\"delta\":500}"), merchantCtx));

        String summary = increaseTool.buildConfirmSummary(
                objectMapper.readTree("{\"templateId\":123,\"delta\":500}"), merchantCtx);
        assertTrue(summary.contains("123"));
        assertTrue(summary.contains("500"));
    }

    @Test
    void shouldForwardIdempotentKeyAndServerHeadersWhenExecutingWriteTool() throws Exception {
        mockCoreServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"code\":\"0\",\"data\":{\"id\":123,\"stock\":600}}"));

        IncreaseCouponStockTool increaseTool = new IncreaseCouponStockTool(couponCoreClient);
        ToolExecutionContext ctx = ToolExecutionContext.builder()
                .traceId("trace-write-1")
                .idempotentKey("hitl-idem-001")
                .userInfo(UserInfo.builder().role(UserRole.MERCHANT).shopId(1001L).userId(2001L).build())
                .build();

        String res = increaseTool.execute(
                objectMapper.readTree("{\"templateId\":123,\"delta\":500,\"shopId\":9999}"), ctx);
        assertTrue(res.contains("\"stock\":600"));

        RecordedRequest req = mockCoreServer.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("/api/coupon/admin/template/increase-stock", req.getPath());
        assertEquals("MERCHANT", req.getHeader("X-Role"));
        assertEquals("1001", req.getHeader("X-Shop-Id"));
        assertEquals("2001", req.getHeader("X-User-Id"));
        assertEquals("hitl-idem-001", req.getHeader(CouponCoreClient.HEADER_IDEMPOTENT_KEY));

        JsonNode body = objectMapper.readTree(req.getBody().readUtf8());
        assertEquals(123L, body.get("templateId").asLong());
        assertEquals(500, body.get("delta").asInt());
        assertNull(body.get("shopId"));
    }

    @Test
    void shouldExecuteRedeemCouponWithCustomerHeaders() throws Exception {
        mockCoreServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"code\":\"0\",\"data\":{\"id\":9001}}"));

        RedeemCouponTool redeemTool = new RedeemCouponTool(couponCoreClient);
        ToolExecutionContext ctx = ToolExecutionContext.builder()
                .traceId("trace-redeem-1")
                .idempotentKey("hitl-idem-002")
                .userInfo(UserInfo.builder().role(UserRole.CUSTOMER).userId(3001L).build())
                .build();

        String res = redeemTool.execute(
                objectMapper.readTree("{\"shopId\":1001,\"templateId\":555,\"userId\":9999}"), ctx);
        assertTrue(res.contains("9001"));

        RecordedRequest req = mockCoreServer.takeRequest(2, TimeUnit.SECONDS);
        assertEquals("/api/coupon/redeem", req.getPath());
        assertEquals("CUSTOMER", req.getHeader("X-Role"));
        assertEquals("3001", req.getHeader("X-User-Id"));
        assertEquals("hitl-idem-002", req.getHeader(CouponCoreClient.HEADER_IDEMPOTENT_KEY));
    }

    @Test
    void shouldPreserveExact19DigitSnowflakeIdFromStringArgument() throws Exception {
        mockCoreServer.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"code\":\"0\",\"data\":{\"id\":\"2132405465335664641\",\"stock\":162}}"));

        IncreaseCouponStockTool increaseTool = new IncreaseCouponStockTool(couponCoreClient);
        ToolExecutionContext ctx = ToolExecutionContext.builder()
                .traceId("trace-snowflake")
                .idempotentKey("hitl-idem-snowflake")
                .userInfo(UserInfo.builder().role(UserRole.MERCHANT).shopId(1001L).userId(2001L).build())
                .build();

        String snowflakeId = "2132405465335664641";
        JsonNode args = objectMapper.readTree("{\"templateId\":\"" + snowflakeId + "\",\"delta\":50}");
        assertNull(increaseTool.validateArguments(args, ctx));
        assertTrue(increaseTool.buildConfirmSummary(args, ctx).contains(snowflakeId));

        increaseTool.execute(args, ctx);
        RecordedRequest req = mockCoreServer.takeRequest(2, TimeUnit.SECONDS);
        JsonNode body = objectMapper.readTree(req.getBody().readUtf8());
        // 精确验证 19 位雪花 ID 末位 41 不丢失（绝不变成 ...64600）
        assertEquals(2132405465335664641L, body.get("templateId").asLong());
    }
}
