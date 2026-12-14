package com.couponcopilot.ai.tool;

import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 只读工具 3：根据购物车商品清单试算 C 端买家的最优可用券与不可用凑单差额。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CalculateBestCouponTool implements AgentTool {

    private final CouponCoreClient couponCoreClient;

    @Override
    public String name() {
        return "calculate_best_coupon";
    }

    @Override
    public Set<UserRole> allowedRoles() {
        return Set.of(UserRole.CUSTOMER);
    }

    @Override
    public String description() {
        return "根据买家购物车商品清单试算卡包中最省钱的优惠券，返回可用券列表（按优惠额降序与最优推荐）及不可用券列表（附凑单差额或商品不符原因）。";
    }

    @Override
    public Map<String, Object> parametersSchema() {
        Map<String, Object> itemProps = new LinkedHashMap<>();
        itemProps.put("goodsCode", Map.of("type", "string", "description", "商品编码，例如 SKU-001"));
        itemProps.put("unitPrice", Map.of("type", "number", "description", "商品单价（元），必须大于 0"));
        itemProps.put("quantity", Map.of("type", "integer", "description", "购买数量，必须大于等于 1"));

        Map<String, Object> itemSchema = new LinkedHashMap<>();
        itemSchema.put("type", "object");
        itemSchema.put("properties", itemProps);
        itemSchema.put("required", List.of("goodsCode", "unitPrice", "quantity"));

        Map<String, Object> props = new LinkedHashMap<>();
        props.put("shopId", Map.of("type", "string", "description", "可选目标结算店铺ID（字符串）；传入时仅当前店铺券和平台券可用"));
        props.put("items", Map.of(
                "type", "array",
                "description", "购物车商品清单（必填，至少 1 项）",
                "items", itemSchema
        ));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", List.of("items"));
        return schema;
    }

    @Override
    public String execute(JsonNode arguments, ToolExecutionContext context) {
        UserInfo userInfo = context != null ? context.getUserInfo() : null;
        if (userInfo == null || userInfo.getRole() != UserRole.CUSTOMER || userInfo.getUserId() == null) {
            return "{\"code\":\"" + AiErrorCode.AI_IDENTITY_INCOMPLETE.code()
                    + "\",\"message\":\"试算最优优惠券需要有效的 CUSTOMER 角色及 X-User-Id 请求头\"}";
        }

        // 买家归属身份严格来自服务端 X-User-Id，忽略模型夹带的 userId（shopId 仅作目标结算店铺过滤条件）
        if (arguments != null && arguments.has("userId")) {
            log.warn("Security guard ignored spoofed userId arg in calculate_best_coupon: userIdArg={}, realUserId={}",
                    arguments.path("userId").asText(null),
                    userInfo.getUserId());
        }

        if (arguments == null || !arguments.has("items") || !arguments.get("items").isArray()
                || arguments.get("items").isEmpty()) {
            return "{\"code\":\"A000001\",\"message\":\"items 购物车商品清单不能为空，每项需包含 goodsCode、unitPrice、quantity\"}";
        }

        List<Map<String, Object>> items = new ArrayList<>();
        for (JsonNode itemNode : arguments.get("items")) {
            String goodsCode = itemNode.path("goodsCode").asText("");
            BigDecimal unitPrice = itemNode.path("unitPrice").isNumber()
                    ? itemNode.get("unitPrice").decimalValue()
                    : null;
            Integer quantity = itemNode.path("quantity").canConvertToInt()
                    ? itemNode.get("quantity").asInt()
                    : null;
            if (goodsCode.isBlank() || unitPrice == null || quantity == null) {
                return "{\"code\":\"A000001\",\"message\":\"购物车商品项缺少必填字段 goodsCode、unitPrice 或 quantity\"}";
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("goodsCode", goodsCode.trim());
            item.put("unitPrice", unitPrice);
            item.put("quantity", quantity);
            items.add(item);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        if (arguments.hasNonNull("shopId")) {
            JsonNode shopNode = arguments.get("shopId");
            try {
                long shopIdVal = shopNode.isIntegralNumber()
                        ? shopNode.asLong()
                        : Long.parseLong(shopNode.asText("").trim());
                payload.put("shopId", shopIdVal);
            } catch (NumberFormatException ignored) {
                // 非法 shopId 忽略
            }
        }
        payload.put("items", items);

        return couponCoreClient.post("/api/coupon/settlement/calculate", payload, context);
    }
}
