package com.couponcopilot.core.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * Knife4j / OpenAPI 3 基础信息与全局调试请求头配置。
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI couponCoreOpenAPI() {
        return new OpenAPI().info(new Info()
                .title("coupon-copilot 卡券核心服务 API")
                .description("高并发卡券核心服务接口文档。演示身份请求头：X-Role (MERCHANT/CUSTOMER)、X-User-Id、X-Shop-Id；链路追踪请求头：X-Trace-Id。")
                .version("v0.1.0"));
    }

    /**
     * 为接口自动补充身份请求头：B 端接口默认示例 MERCHANT（带 X-Shop-Id），C 端接口默认示例 CUSTOMER（免填 X-Shop-Id），
     * 并为 X-Role 提供枚举可选值（MERCHANT / CUSTOMER）。
     */
    @Bean
    public OperationCustomizer globalIdentityHeaderCustomizer() {
        return (operation, handlerMethod) -> {
            String controllerName = handlerMethod.getBeanType().getSimpleName();
            boolean isCustomerApi = controllerName.contains("Customer") || controllerName.contains("Settlement");

            StringSchema roleSchema = new StringSchema();
            roleSchema.setEnum(List.of("MERCHANT", "CUSTOMER"));
            String defaultRole = isCustomerApi ? "CUSTOMER" : "MERCHANT";

            addHeaderIfAbsent(operation, "X-Role", "调用方角色：MERCHANT(B端商家) / CUSTOMER(C端买家)",
                    roleSchema, defaultRole);
            if (!isCustomerApi) {
                addHeaderIfAbsent(operation, "X-Shop-Id", "店铺ID（B端店铺券操作必填）",
                        new StringSchema(), "1001");
            }
            addHeaderIfAbsent(operation, "X-User-Id", "用户ID（C端操作必填，B端代表运营ID）",
                    new StringSchema(), "2001");
            return operation;
        };
    }

    private void addHeaderIfAbsent(Operation operation,
                                   String name,
                                   String description,
                                   Schema<?> schema,
                                   String example) {
        boolean exists = operation.getParameters() != null
                && operation.getParameters().stream().anyMatch(p -> name.equalsIgnoreCase(p.getName()));
        if (exists) {
            return;
        }
        operation.addParametersItem(new Parameter()
                .in("header")
                .name(name)
                .description(description)
                .required(false)
                .schema(schema)
                .example(example));
    }
}
