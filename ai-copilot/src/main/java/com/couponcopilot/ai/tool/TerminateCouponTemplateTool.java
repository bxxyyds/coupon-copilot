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
 * 写工具 3：B 端紧急下线优惠券模板（高危写操作，强制经 HITL 人工确认）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TerminateCouponTemplateTool implements AgentTool {

    private final CouponCoreClient couponCoreClient;

    @Override
    public String name() {
        return "terminate_coupon_template";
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
        return "紧急下线当前商家的指定优惠券模板（高危写操作，下线后不可再领取或增发，将生成人工确认卡片）。需提供 templateId。";
    }

    @Override
    public Map<String, Object> parametersSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("templateId", Map.of("type", "string", "description", "待紧急下线的优惠券模板 ID（19位数字字符串，请原样传字符串防止精度丢失）"));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", List.of("templateId"));
        return schema;
    }

    @Override
    public String validateArguments(JsonNode args, ToolExecutionContext context) {
        UserInfo userInfo = context != null ? context.getUserInfo() : null;
        if (userInfo == null || userInfo.getRole() != UserRole.MERCHANT || userInfo.getShopId() == null) {
            return "下线优惠券模板需要有效的 MERCHANT 角色及 X-Shop-Id 请求头";
        }
        if (parseLongField(args, "templateId") == null) {
            return "缺少必填参数：优惠券模板ID templateId";
        }
        return null;
    }

    @Override
    public String buildConfirmSummary(JsonNode args, ToolExecutionContext context) {
        Long templateId = parseLongField(args, "templateId");
        Long shopId = context != null && context.getUserInfo() != null ? context.getUserInfo().getShopId() : null;
        return String.format("确认紧急下线店铺 %s 的优惠券模板 %s？（下线后不可恢复或增发）", shopId, templateId);
    }

    @Override
    public String execute(JsonNode arguments, ToolExecutionContext context) {
        String err = validateArguments(arguments, context);
        if (err != null) {
            return "{\"code\":\"" + AiErrorCode.AI_IDENTITY_INCOMPLETE.code() + "\",\"message\":\"" + err + "\"}";
        }
        if (arguments.has("shopId") || arguments.has("userId")) {
            log.warn("Security guard ignored spoofed identity args in terminate_coupon_template");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("templateId", parseLongField(arguments, "templateId"));
        return couponCoreClient.post("/api/coupon/admin/template/terminate", payload, context);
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
