package com.couponcopilot.ai.service;

import com.couponcopilot.ai.config.AiAgentProperties;
import com.couponcopilot.ai.dao.entity.AiActionConfirmDO;
import com.couponcopilot.ai.dao.mapper.AiActionConfirmMapper;
import com.couponcopilot.ai.dto.resp.AiActionConfirmResp;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.ai.tool.AgentTool;
import com.couponcopilot.ai.tool.ToolExecutionContext;
import com.couponcopilot.ai.tool.ToolRegistry;
import com.couponcopilot.common.context.UserContext;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.exception.ClientException;
import com.couponcopilot.common.exception.ServiceException;
import com.couponcopilot.common.result.Result;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * Human-in-the-Loop（HITL）人工确认状态机服务：
 * 1. 写工具落库 PENDING（持久化待执行参数，防参数漂移）
 * 2. 确认时经归属校验 + 时效校验 + CAS 原子抢占（PENDING -> EXECUTING）
 * 3. 在事务外执行落库 arguments_json 并透传 X-Idempotent-Key，再回写 EXECUTED / FAILED
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiActionConfirmService {

    private final AiActionConfirmMapper confirmMapper;
    private final ToolRegistry toolRegistry;
    private final AiAgentProperties agentProperties;
    private final ObjectMapper objectMapper;

    /**
     * 为高危写工具创建 PENDING 确认单并落库。
     */
    public AiActionConfirmDO createPendingAction(String sessionId,
                                                 AgentTool tool,
                                                 JsonNode arguments,
                                                 ToolExecutionContext context) {
        UserInfo userInfo = context != null ? context.getUserInfo() : null;
        if (userInfo == null || userInfo.getRole() == null || userInfo.getUserId() == null) {
            throw new ClientException(AiErrorCode.AI_IDENTITY_INCOMPLETE);
        }

        int expireMinutes = Math.max(1, agentProperties.getConfirmExpireMinutes());
        LocalDateTime expireTime = LocalDateTime.now().plusMinutes(expireMinutes);
        String argsJson = arguments != null ? arguments.toString() : "{}";
        String summary = tool.buildConfirmSummary(arguments, context);
        String idempotentKey = "hitl-" + UUID.randomUUID().toString().replace("-", "");

        AiActionConfirmDO entity = AiActionConfirmDO.builder()
                .sessionId(sessionId)
                .userId(userInfo.getUserId())
                .shopId(userInfo.getShopId())
                .roleType(userInfo.getRole().name())
                .toolName(tool.name())
                .argumentsJson(argsJson)
                .summaryText(summary)
                .idempotentKey(idempotentKey)
                .status(AiActionConfirmDO.STATUS_PENDING)
                .expireTime(expireTime)
                .build();

        confirmMapper.insert(entity);
        log.info("Created HITL pending action: id={}, tool={}, userId={}, shopId={}, expireTime={}",
                entity.getId(), entity.getToolName(), entity.getUserId(), entity.getShopId(), expireTime);
        return entity;
    }

    /**
     * 用户点击确认：校验归属与时效 -> CAS 抢占 -> 执行落库参数（事务外）-> 回写最终状态。
     */
    public AiActionConfirmResp confirmAction(Long actionId) {
        UserInfo currentUser = requireCurrentUser();
        AiActionConfirmDO record = confirmMapper.selectById(actionId);
        if (record == null) {
            throw new ServiceException(AiErrorCode.AI_ACTION_NOT_FOUND);
        }
        verifyOwnership(record, currentUser);

        LocalDateTime now = LocalDateTime.now();
        // 已执行成功时直接幂等返回首次结果，避免连点报错
        if (AiActionConfirmDO.STATUS_EXECUTED.equals(record.getStatus())) {
            return toResp(record, true);
        }
        if (AiActionConfirmDO.STATUS_EXECUTING.equals(record.getStatus())) {
            throw new ServiceException(AiErrorCode.AI_ACTION_EXECUTING);
        }
        if (AiActionConfirmDO.STATUS_EXPIRED.equals(record.getStatus())
                || (record.getExpireTime() != null && !record.getExpireTime().isAfter(now))) {
            confirmMapper.casMarkExpired(actionId, now);
            throw new ServiceException(AiErrorCode.AI_ACTION_EXPIRED);
        }
        if (!AiActionConfirmDO.STATUS_PENDING.equals(record.getStatus())) {
            throw new ServiceException(AiErrorCode.AI_ACTION_STATE_INVALID);
        }

        // 原子 CAS 抢占执行权（无长事务）
        int updated = confirmMapper.casMarkExecuting(actionId, now);
        if (updated == 0) {
            AiActionConfirmDO latest = confirmMapper.selectById(actionId);
            if (latest != null && AiActionConfirmDO.STATUS_EXECUTED.equals(latest.getStatus())) {
                return toResp(latest, true);
            }
            if (latest != null && AiActionConfirmDO.STATUS_EXECUTING.equals(latest.getStatus())) {
                throw new ServiceException(AiErrorCode.AI_ACTION_EXECUTING);
            }
            if (latest != null && (AiActionConfirmDO.STATUS_EXPIRED.equals(latest.getStatus())
                    || (latest.getExpireTime() != null && !latest.getExpireTime().isAfter(now)))) {
                throw new ServiceException(AiErrorCode.AI_ACTION_EXPIRED);
            }
            throw new ServiceException(AiErrorCode.AI_ACTION_STATE_INVALID);
        }

        // 在事务外严格执行落库保存的 arguments_json，绝不重新询问大模型
        String resultJson = executePersistedAction(record);
        String finalStatus = isDownstreamSuccess(resultJson)
                ? AiActionConfirmDO.STATUS_EXECUTED
                : AiActionConfirmDO.STATUS_FAILED;
        confirmMapper.markFinished(actionId, finalStatus, resultJson);

        record.setStatus(finalStatus);
        record.setResultJson(resultJson);
        log.info("Finished HITL action: id={}, tool={}, finalStatus={}", actionId, record.getToolName(), finalStatus);
        return toResp(record, false);
    }

    /**
     * 用户点击拒绝/取消：校验归属后通过 CAS 将 PENDING 置为 REJECTED。
     */
    public AiActionConfirmResp rejectAction(Long actionId) {
        UserInfo currentUser = requireCurrentUser();
        AiActionConfirmDO record = confirmMapper.selectById(actionId);
        if (record == null) {
            throw new ServiceException(AiErrorCode.AI_ACTION_NOT_FOUND);
        }
        verifyOwnership(record, currentUser);

        if (AiActionConfirmDO.STATUS_REJECTED.equals(record.getStatus())) {
            return toResp(record, true);
        }
        if (!AiActionConfirmDO.STATUS_PENDING.equals(record.getStatus())) {
            throw new ServiceException(AiErrorCode.AI_ACTION_STATE_INVALID);
        }

        int updated = confirmMapper.casMarkRejected(actionId);
        if (updated == 0) {
            throw new ServiceException(AiErrorCode.AI_ACTION_STATE_INVALID);
        }
        record.setStatus(AiActionConfirmDO.STATUS_REJECTED);
        log.info("Rejected HITL action: id={}, tool={}, userId={}", actionId, record.getToolName(), currentUser.getUserId());
        return toResp(record, false);
    }

    private String executePersistedAction(AiActionConfirmDO record) {
        AgentTool tool = toolRegistry.findByName(record.getToolName()).orElse(null);
        UserRole role = UserRole.fromHeader(record.getRoleType());
        if (tool == null || !toolRegistry.isAllowed(tool, role)) {
            return "{\"code\":\"" + AiErrorCode.AI_TOOL_FORBIDDEN.code() + "\",\"message\":\"目标工具不可用或角色无权限\"}";
        }
        try {
            JsonNode argsNode = objectMapper.readTree(
                    StringUtils.hasText(record.getArgumentsJson()) ? record.getArgumentsJson() : "{}");
            ToolExecutionContext execCtx = ToolExecutionContext.builder()
                    .userInfo(UserInfo.builder()
                            .role(role)
                            .userId(record.getUserId())
                            .shopId(record.getShopId())
                            .build())
                    .traceId(MDC.get(Result.TRACE_ID_MDC_KEY))
                    .idempotentKey(record.getIdempotentKey())
                    .build();
            return tool.execute(argsNode, execCtx);
        } catch (Exception ex) {
            log.error("Failed to execute persisted HITL action id={}", record.getId(), ex);
            return "{\"code\":\"B000001\",\"message\":\"执行人工确认操作时发生内部异常\"}";
        }
    }

    private boolean isDownstreamSuccess(String resultJson) {
        if (!StringUtils.hasText(resultJson)) {
            return false;
        }
        try {
            JsonNode node = objectMapper.readTree(resultJson);
            return Result.SUCCESS_CODE.equals(node.path("code").asText(""));
        } catch (Exception ex) {
            return false;
        }
    }

    private AiActionConfirmResp toResp(AiActionConfirmDO record, boolean duplicate) {
        JsonNode resultNode = null;
        if (StringUtils.hasText(record.getResultJson())) {
            try {
                resultNode = objectMapper.readTree(record.getResultJson());
            } catch (Exception ignored) {
                // 非法 JSON 忽略，保持 null
            }
        }
        return AiActionConfirmResp.builder()
                .actionId(record.getId() != null ? String.valueOf(record.getId()) : null)
                .toolName(record.getToolName())
                .status(record.getStatus())
                .summaryText(record.getSummaryText())
                .result(resultNode)
                .duplicate(duplicate)
                .expireTime(record.getExpireTime())
                .build();
    }

    private static UserInfo requireCurrentUser() {
        UserInfo user = UserContext.get();
        if (user == null || user.getRole() == null || user.getUserId() == null) {
            throw new ClientException(AiErrorCode.AI_IDENTITY_INCOMPLETE);
        }
        return user;
    }

    private static void verifyOwnership(AiActionConfirmDO record, UserInfo currentUser) {
        boolean sameUser = Objects.equals(record.getUserId(), currentUser.getUserId());
        boolean sameRole = Objects.equals(record.getRoleType(), currentUser.getRole().name());
        boolean sameShop = currentUser.getRole() != UserRole.MERCHANT
                || Objects.equals(record.getShopId(), currentUser.getShopId());
        if (!sameUser || !sameRole || !sameShop) {
            throw new ClientException(AiErrorCode.AI_ACTION_FORBIDDEN);
        }
    }
}
