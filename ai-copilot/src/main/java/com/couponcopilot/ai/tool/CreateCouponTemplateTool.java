package com.couponcopilot.ai.tool;

import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 写工具 1：B 端创建优惠券模板（高危写操作，强制经 HITL 人工确认）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CreateCouponTemplateTool implements AgentTool {

    private final CouponCoreClient couponCoreClient;

    @Override
    public String name() {
        return "create_coupon_template";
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
        return "为当前商家创建优惠券模板（高危写操作，触发人工确认卡片，不会直接写库）。需提供 name、source(0店铺券/1平台券)、target(0指定商品/1全店通用)、type(0立减/1满减/2折扣)、validStartTime、validEndTime、stock、receiveRule(JSON字符串)、consumeRule(JSON字符串)。";
    }

    @Override
    public Map<String, Object> parametersSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("name", Map.of("type", "string", "description", "优惠券名称，如 双十二满200减30店铺券"));
        props.put("source", Map.of("type", "integer", "description", "来源：0店铺券，1平台券"));
        props.put("target", Map.of("type", "integer", "description", "适用对象：0指定商品，1全店通用"));
        props.put("goodsCode", Map.of("type", "string", "description", "商品编码（target=0指定商品时必填，全店通用留空）"));
        props.put("type", Map.of("type", "integer", "description", "券类型：0立减，1满减，2折扣"));
        props.put("validStartTime", Map.of("type", "string", "description", "生效开始时间，格式 yyyy-MM-dd HH:mm:ss"));
        props.put("validEndTime", Map.of("type", "string", "description", "生效结束时间，格式 yyyy-MM-dd HH:mm:ss"));
        props.put("stock", Map.of("type", "integer", "description", "初始发行库存，必须大于 0"));
        props.put("receiveRule", Map.of("type", "string", "description", "领取规则 JSON 字符串，如 {\"limitPerPerson\":2}"));
        props.put("consumeRule", Map.of("type", "string", "description", "使用规则 JSON 字符串，如 {\"termsOfUse\":200,\"maximumDiscountAmount\":30}"));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", List.of("name", "source", "target", "type", "validStartTime", "validEndTime", "stock", "receiveRule", "consumeRule"));
        return schema;
    }

    @Override
    public String validateArguments(JsonNode args, ToolExecutionContext context) {
        UserInfo userInfo = context != null ? context.getUserInfo() : null;
        if (userInfo == null || userInfo.getRole() != UserRole.MERCHANT || userInfo.getShopId() == null) {
            return "创建优惠券模板需要有效的 MERCHANT 角色及 X-Shop-Id 请求头";
        }
        if (args == null || !args.isObject()) {
            return "缺少建券参数";
        }
        if (!StringUtils.hasText(args.path("name").asText(null))) {
            return "优惠券名称 name 不能为空";
        }
        if (!args.hasNonNull("source") || !args.hasNonNull("target") || !args.hasNonNull("type")) {
            return "source、target、type 为必填整数参数";
        }
        if (args.path("target").asInt(-1) == 0 && !StringUtils.hasText(args.path("goodsCode").asText(null))) {
            return "适用对象为指定商品(target=0)时必须提供商品编码 goodsCode";
        }
        if (!StringUtils.hasText(args.path("validStartTime").asText(null))
                || !StringUtils.hasText(args.path("validEndTime").asText(null))) {
            return "生效开始时间 validStartTime 与结束时间 validEndTime 不能为空";
        }
        if (!args.hasNonNull("stock") || args.path("stock").asInt(0) <= 0) {
            return "发行库存 stock 必须为大于 0 的整数";
        }
        if (!StringUtils.hasText(args.path("receiveRule").asText(null))
                || !StringUtils.hasText(args.path("consumeRule").asText(null))) {
            return "领取规则 receiveRule 与使用规则 consumeRule 不能为空";
        }
        return null;
    }

    @Override
    public String buildConfirmSummary(JsonNode args, ToolExecutionContext context) {
        String name = args.path("name").asText("未命名券");
        int stock = args.path("stock").asInt(0);
        int type = args.path("type").asInt(-1);
        String typeLabel = switch (type) {
            case 0 -> "立减券";
            case 1 -> "满减券";
            case 2 -> "折扣券";
            default -> "优惠券";
        };
        Long shopId = context != null && context.getUserInfo() != null ? context.getUserInfo().getShopId() : null;
        return String.format("确认在店铺 %s 创建%s「%s」，初始库存 %d 张，有效期 %s 至 %s？",
                shopId, typeLabel, name, stock,
                args.path("validStartTime").asText(""), args.path("validEndTime").asText(""));
    }

    @Override
    public String execute(JsonNode arguments, ToolExecutionContext context) {
        String err = validateArguments(arguments, context);
        if (err != null) {
            return "{\"code\":\"" + AiErrorCode.AI_IDENTITY_INCOMPLETE.code() + "\",\"message\":\"" + err + "\"}";
        }
        if (arguments.has("shopId") || arguments.has("userId")) {
            log.warn("Security guard ignored spoofed identity args in create_coupon_template");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("name", arguments.path("name").asText().trim());
        payload.put("source", arguments.path("source").asInt());
        payload.put("target", arguments.path("target").asInt());
        if (StringUtils.hasText(arguments.path("goodsCode").asText(null))) {
            payload.put("goodsCode", arguments.path("goodsCode").asText().trim());
        }
        payload.put("type", arguments.path("type").asInt());
        payload.put("validStartTime", arguments.path("validStartTime").asText().trim());
        payload.put("validEndTime", arguments.path("validEndTime").asText().trim());
        payload.put("stock", arguments.path("stock").asInt());
        payload.put("receiveRule", arguments.path("receiveRule").asText().trim());
        payload.put("consumeRule", arguments.path("consumeRule").asText().trim());

        return couponCoreClient.post("/api/coupon/admin/template/create", payload, context);
    }
}
