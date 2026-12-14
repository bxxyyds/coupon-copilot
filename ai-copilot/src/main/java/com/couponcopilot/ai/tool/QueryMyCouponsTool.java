package com.couponcopilot.ai.tool;

import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 只读工具 2：查询当前 C 端买家的卡包优惠券列表。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QueryMyCouponsTool implements AgentTool {

    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_PAGE_SIZE = 20;

    private final CouponCoreClient couponCoreClient;

    @Override
    public String name() {
        return "query_my_coupons";
    }

    @Override
    public Set<UserRole> allowedRoles() {
        return Set.of(UserRole.CUSTOMER);
    }

    @Override
    public String description() {
        return "查询当前 C 端买家已领取的优惠券卡包列表，可按状态筛选：0未使用、1锁定中、2已使用、3已过期、4已撤回。";
    }

    @Override
    public Map<String, Object> parametersSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("status", Map.of("type", "integer", "description", "优惠券状态筛选：0未使用，1锁定中，2已使用，3已过期，4已撤回（可选）"));
        props.put("current", Map.of("type", "integer", "description", "页码，默认 1（可选）"));
        props.put("size", Map.of("type", "integer", "description", "每页条数，默认 10，最大 20（可选）"));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", List.of());
        return schema;
    }

    @Override
    public String execute(JsonNode arguments, ToolExecutionContext context) {
        UserInfo userInfo = context != null ? context.getUserInfo() : null;
        if (userInfo == null || userInfo.getRole() != UserRole.CUSTOMER || userInfo.getUserId() == null) {
            return "{\"code\":\"" + AiErrorCode.AI_IDENTITY_INCOMPLETE.code()
                    + "\",\"message\":\"查询个人卡包需要有效的 CUSTOMER 角色及 X-User-Id 请求头\"}";
        }

        // 防跨用户越权：严格忽略模型参数中伪造的 userId / shopId，身份一律由服务端 UserContext 注入
        if (arguments != null && (arguments.has("userId") || arguments.has("shopId"))) {
            log.warn("Security guard ignored spoofed identity args in query_my_coupons: userIdArg={}, shopIdArg={}, realUserId={}",
                    arguments.path("userId").asText(null),
                    arguments.path("shopId").asText(null),
                    userInfo.getUserId());
        }

        Map<String, String> query = new LinkedHashMap<>();
        int current = readPositiveInt(arguments, "current", 1, Integer.MAX_VALUE);
        int size = readPositiveInt(arguments, "size", DEFAULT_PAGE_SIZE, MAX_PAGE_SIZE);
        query.put("current", String.valueOf(current));
        query.put("size", String.valueOf(size));

        if (arguments != null && arguments.hasNonNull("status") && arguments.get("status").canConvertToInt()) {
            query.put("status", String.valueOf(arguments.get("status").asInt()));
        }
        return couponCoreClient.get("/api/coupon/user-coupons", query, context);
    }

    private static int readPositiveInt(JsonNode args, String field, int defaultVal, int maxVal) {
        if (args == null || !args.hasNonNull(field) || !args.get(field).canConvertToInt()) {
            return defaultVal;
        }
        int val = args.get(field).asInt();
        if (val < 1) {
            return defaultVal;
        }
        return Math.min(val, maxVal);
    }
}
