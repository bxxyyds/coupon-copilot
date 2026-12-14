package com.couponcopilot.ai.tool;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 只读工具 3：根据购物车商品清单试算 C 端买家的最优可用券与不可用凑单差额。
 */
@Component
@RequiredArgsConstructor
public class CalculateBestCouponTool implements AgentTool {

    private final CouponCoreClient couponCoreClient;

    @Override
    public String name() {
        return "calculate_best_coupon";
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
        props.put("shopId", Map.of("type", "integer", "description", "可选目标结算店铺ID；传入时仅当前店铺券和平台券可用"));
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
        if (arguments.hasNonNull("shopId") && arguments.get("shopId").canConvertToLong()) {
            payload.put("shopId", arguments.get("shopId").asLong());
        }
        payload.put("items", items);

        return couponCoreClient.post("/api/coupon/settlement/calculate", payload, context);
    }
}
