package com.couponcopilot.ai.tool;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 只读工具 2：查询当前 C 端买家的卡包优惠券列表。
 */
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
