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
 * 写工具 2：B 端增发优惠券库存（高危写操作，强制经 HITL 人工确认）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IncreaseCouponStockTool implements AgentTool {

    private final CouponCoreClient couponCoreClient;

    @Override
    public String name() {
        return "increase_coupon_stock";
    }

    @Override
    public Set<UserRole> allowedRoles() {
        return Set.of(UserRole.MERCHANT);
    }

    @Override
    public boolean requiresConfirmation() {
        return true;
    }

    @Override
    public String description() {
        return "为当前商家的指定优惠券模板增发库存（高危写操作，将生成人工确认卡片）。需提供 templateId 与正整数 delta。";
    }

    @Override
    public Map<String, Object> parametersSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("templateId", Map.of("type", "string", "description", "优惠券模板 ID（19位数字字符串，请原样传字符串防止精度丢失）"));
        props.put("delta", Map.of("type", "integer", "description", "增发库存数量（正整数，如 500）"));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", List.of("templateId", "delta"));
        return schema;
    }

    @Override
    public String validateArguments(JsonNode args, ToolExecutionContext context) {
        UserInfo userInfo = context != null ? context.getUserInfo() : null;
        if (userInfo == null || userInfo.getRole() != UserRole.MERCHANT || userInfo.getShopId() == null) {
            return "增发库存需要有效的 MERCHANT 角色及 X-Shop-Id 请求头";
        }
        if (parseLongField(args, "templateId") == null) {
            return "缺少必填参数：优惠券模板ID templateId";
        }
        if (!args.hasNonNull("delta") || !args.get("delta").canConvertToInt() || args.get("delta").asInt() <= 0) {
            return "增发数量 delta 必须为大于 0 的整数";
        }
        return null;
    }

    @Override
    public String buildConfirmSummary(JsonNode args, ToolExecutionContext context) {
        Long templateId = parseLongField(args, "templateId");
        int delta = args.path("delta").asInt();
        Long shopId = context != null && context.getUserInfo() != null ? context.getUserInfo().getShopId() : null;
        return String.format("确认为店铺 %s 的优惠券模板 %s 增发 %d 张库存？", shopId, templateId, delta);
    }

    @Override
    public String execute(JsonNode arguments, ToolExecutionContext context) {
        String err = validateArguments(arguments, context);
        if (err != null) {
            return "{\"code\":\"" + AiErrorCode.AI_IDENTITY_INCOMPLETE.code() + "\",\"message\":\"" + err + "\"}";
        }
        if (arguments.has("shopId") || arguments.has("userId")) {
            log.warn("Security guard ignored spoofed identity args in increase_coupon_stock");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("templateId", parseLongField(arguments, "templateId"));
        payload.put("delta", arguments.get("delta").asInt());
        return couponCoreClient.post("/api/coupon/admin/template/increase-stock", payload, context);
    }

    private static Long parseLongField(JsonNode args, String field) {
        if (args == null || !args.hasNonNull(field)) {
            return null;
        }
        JsonNode node = args.get(field);
        if (node.isIntegralNumber()) {
            return node.asLong();
        }
        String text = node.asText("").trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
