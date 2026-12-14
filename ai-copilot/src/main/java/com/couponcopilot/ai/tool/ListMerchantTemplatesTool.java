package com.couponcopilot.ai.tool;

import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 只读工具 1：查询 B 端商家优惠券模板列表（支持名称模糊搜、状态、券类型及低库存筛选）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ListMerchantTemplatesTool implements AgentTool {

    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_PAGE_SIZE = 20;

    private final CouponCoreClient couponCoreClient;
    private final ObjectMapper objectMapper;

    @Override
    public String name() {
        return "list_merchant_templates";
    }

    @Override
    public Set<UserRole> allowedRoles() {
        return Set.of(UserRole.MERCHANT);
    }

    @Override
    public String description() {
        return "查询当前商家的优惠券模板分页列表，支持按名称模糊搜索、状态(0生效中/1已结束)、券类型(0立减/1满减/2折扣)及低库存阈值(maxStock，查询剩余库存严格小于该值的券，如查快没库存的券可传 maxStock=100)筛选。";
    }

    @Override
    public Map<String, Object> parametersSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("name", Map.of("type", "string", "description", "优惠券名称模糊关键词（可选）"));
        props.put("status", Map.of("type", "integer", "description", "状态筛选：0生效中，1已结束（可选）"));
        props.put("type", Map.of("type", "integer", "description", "券类型筛选：0立减，1满减，2折扣（可选）"));
        props.put("maxStock", Map.of("type", "integer", "description", "低库存阈值，筛选剩余库存严格小于该值的券，例如 100（可选）"));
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
        if (userInfo == null || userInfo.getRole() != UserRole.MERCHANT || userInfo.getShopId() == null) {
            return "{\"code\":\"" + AiErrorCode.AI_IDENTITY_INCOMPLETE.code()
                    + "\",\"message\":\"查询商家券模板需要有效的 MERCHANT 角色及 X-Shop-Id 请求头\"}";
        }

        // 防跨店越权：严格忽略模型参数中伪造的 shopId / userId，身份一律由服务端 UserContext 注入
        if (arguments != null && (arguments.has("shopId") || arguments.has("userId"))) {
            log.warn("Security guard ignored spoofed identity args in list_merchant_templates: shopIdArg={}, userIdArg={}, realShopId={}",
                    arguments.path("shopId").asText(null),
                    arguments.path("userId").asText(null),
                    userInfo.getShopId());
        }

        Map<String, String> query = new LinkedHashMap<>();
        int current = readPositiveInt(arguments, "current", 1, Integer.MAX_VALUE);
        int size = readPositiveInt(arguments, "size", DEFAULT_PAGE_SIZE, MAX_PAGE_SIZE);
        query.put("current", String.valueOf(current));
        query.put("size", String.valueOf(size));

        if (arguments != null && arguments.isObject()) {
            String name = arguments.path("name").asText(null);
            if (StringUtils.hasText(name)) {
                query.put("name", name.trim());
            }
            if (arguments.hasNonNull("status") && arguments.get("status").canConvertToInt()) {
                query.put("status", String.valueOf(arguments.get("status").asInt()));
            }
            if (arguments.hasNonNull("type") && arguments.get("type").canConvertToInt()) {
                query.put("type", String.valueOf(arguments.get("type").asInt()));
            }
            if (arguments.hasNonNull("maxStock") && arguments.get("maxStock").canConvertToInt()) {
                int maxStock = arguments.get("maxStock").asInt();
                if (maxStock > 0) {
                    query.put("maxStock", String.valueOf(maxStock));
                }
            }
        }
        String rawJson = couponCoreClient.get("/api/coupon/admin/template/page", query, context);
        return compactTemplatePageJson(rawJson);
    }

    /**
     * 对下游分页结果做字段投影瘦身，剔除 createTime/updateTime 等与模型回答无关的冗余字段，
     * 防止大列表 JSON 叠加工具 Schema 撑爆本地模型默认 4096 上下文窗口导致输出截断。
     */
    private String compactTemplatePageJson(String rawJson) {
        try {
            JsonNode root = objectMapper.readTree(rawJson);
            if (!"0".equals(root.path("code").asText(""))) {
                return rawJson;
            }
            JsonNode data = root.path("data");
            JsonNode records = data.path("records");
            if (!records.isArray()) {
                return rawJson;
            }
            List<Map<String, Object>> compactRecords = new ArrayList<>(records.size());
            for (JsonNode r : records) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", r.path("id").asText());
                item.put("shopId", r.path("shopId").asText());
                item.put("name", r.path("name").asText());
                item.put("type", r.path("type").asInt());
                item.put("status", r.path("status").asInt());
                item.put("stock", r.path("stock").asInt());
                item.put("validEndTime", r.path("validEndTime").asText());
                if (r.hasNonNull("consumeRule")) {
                    item.put("consumeRule", r.path("consumeRule").asText());
                }
                compactRecords.add(item);
            }
            Map<String, Object> compactData = new LinkedHashMap<>();
            compactData.put("total", data.path("total").asLong());
            compactData.put("current", data.path("current").asLong());
            compactData.put("size", data.path("size").asLong());
            compactData.put("records", compactRecords);

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("code", "0");
            out.put("data", compactData);
            return objectMapper.writeValueAsString(out);
        } catch (Exception ex) {
            return rawJson;
        }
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
