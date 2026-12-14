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
 * 写工具 4：C 端买家领取优惠券（写操作，经 HITL 人工确认后执行）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedeemCouponTool implements AgentTool {

    private final CouponCoreClient couponCoreClient;

    @Override
    public String name() {
        return "redeem_coupon";
    }

    @Override
    public Set<UserRole> allowedRoles() {
        return Set.of(UserRole.CUSTOMER);
    }

    @Override
    public boolean requiresConfirmation() {
        return true;
    }

    @Override
    public String description() {
        return "为当前 C 端买家领取指定优惠券（写操作，将生成人工确认卡片）。需提供目标券的 shopId（平台券传 0）与 templateId。";
    }

    @Override
    public Map<String, Object> parametersSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("shopId", Map.of("type", "string", "description", "优惠券所属店铺 ID（字符串，平台券填 \"0\"）"));
        props.put("templateId", Map.of("type", "string", "description", "要领取的优惠券模板 ID（19位数字字符串，请原样传字符串防止精度丢失）"));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", List.of("shopId", "templateId"));
        return schema;
    }

    @Override
    public String validateArguments(JsonNode args, ToolExecutionContext context) {
        UserInfo userInfo = context != null ? context.getUserInfo() : null;
        if (userInfo == null || userInfo.getRole() != UserRole.CUSTOMER || userInfo.getUserId() == null) {
            return "领取优惠券需要有效的 CUSTOMER 角色及 X-User-Id 请求头";
        }
        Long shopId = parseLongField(args, "shopId");
        if (shopId == null || shopId < 0) {
            return "缺少必填参数：目标券所属店铺ID shopId（平台券传 0）";
        }
        if (parseLongField(args, "templateId") == null) {
            return "缺少必填参数：优惠券模板ID templateId";
        }
        return null;
    }

    @Override
    public String buildConfirmSummary(JsonNode args, ToolExecutionContext context) {
        Long shopId = parseLongField(args, "shopId");
        Long templateId = parseLongField(args, "templateId");
        return String.format("确认领取店铺 %s 的优惠券模板 %s 到您的卡包？", shopId, templateId);
    }

    @Override
    public String execute(JsonNode arguments, ToolExecutionContext context) {
        String err = validateArguments(arguments, context);
        if (err != null) {
            return "{\"code\":\"" + AiErrorCode.AI_IDENTITY_INCOMPLETE.code() + "\",\"message\":\"" + err + "\"}";
        }
        if (arguments.has("userId")) {
            log.warn("Security guard ignored spoofed userId arg in redeem_coupon");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("shopId", parseLongField(arguments, "shopId"));
        payload.put("templateId", parseLongField(arguments, "templateId"));
        return couponCoreClient.post("/api/coupon/redeem", payload, context);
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
