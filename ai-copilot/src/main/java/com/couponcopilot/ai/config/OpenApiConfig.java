package com.couponcopilot.ai.config;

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
 * Knife4j / OpenAPI 3 基础信息与调试请求头配置。
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI aiCopilotOpenAPI() {
        return new OpenAPI().info(new Info()
                .title("coupon-copilot AI 副驾驶服务 API")
                .description("AI 营销副驾驶流式对话接口文档。身份请求头：X-Role (MERCHANT/CUSTOMER)、X-User-Id、X-Shop-Id；链路追踪请求头：X-Trace-Id。")
                .version("v0.2.0"));
    }

    @Bean
    public OperationCustomizer aiIdentityHeaderCustomizer() {
        return (operation, handlerMethod) -> {
            StringSchema roleSchema = new StringSchema();
            roleSchema.setEnum(List.of("MERCHANT", "CUSTOMER"));

            addHeaderIfAbsent(operation, "X-Role", "调用方角色：MERCHANT(B端商家) / CUSTOMER(C端买家)",
                    roleSchema, "MERCHANT");
            addHeaderIfAbsent(operation, "X-Shop-Id", "店铺ID（B端商家必填）",
                    new StringSchema(), "1001");
            addHeaderIfAbsent(operation, "X-User-Id", "用户ID",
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
