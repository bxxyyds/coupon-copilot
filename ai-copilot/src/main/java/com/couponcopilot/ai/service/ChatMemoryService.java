package com.couponcopilot.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.couponcopilot.ai.config.AiAgentProperties;
import com.couponcopilot.ai.dao.entity.ChatMessageDO;
import com.couponcopilot.ai.dao.entity.ChatSessionDO;
import com.couponcopilot.ai.dao.mapper.ChatMessageMapper;
import com.couponcopilot.ai.dao.mapper.ChatSessionMapper;
import com.couponcopilot.ai.dto.resp.ChatMessageResp;
import com.couponcopilot.ai.dto.resp.ChatSessionResp;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.ai.llm.ChatMessage;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.exception.ClientException;
import com.couponcopilot.common.exception.ServiceException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 会话持久化与最近 N 轮上下文记忆服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatMemoryService {

    private static final int MAX_TITLE_LENGTH = 30;
    private static final int MAX_SESSION_LIST = 30;
    private static final int MAX_MESSAGE_LIST = 100;

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final AiAgentProperties agentProperties;
    private final ObjectMapper objectMapper;

    /**
     * 确保会话存在且归属当前用户与角色；未携带完整身份（匿名请求）时返回 false，降级为无状态单轮。
     */
    public boolean ensureSession(String sessionId, UserInfo userInfo, String firstUserMessage) {
        if (!isPersistableUser(userInfo) || !StringUtils.hasText(sessionId)) {
            return false;
        }
        ChatSessionDO existing = sessionMapper.selectById(sessionId);
        if (existing != null) {
            verifySessionOwnership(existing, userInfo);
            return true;
        }

        ChatSessionDO created = ChatSessionDO.builder()
                .id(sessionId)
                .userId(userInfo.getUserId())
                .roleType(userInfo.getRole().name())
                .title(buildSessionTitle(firstUserMessage))
                .build();
        sessionMapper.insert(created);
        return true;
    }

    /**
     * 加载指定会话最近 N 轮（最多 N*2 条）历史消息，按时间正序返回用于拼装上下文。
     */
    public List<ChatMessage> loadRecentMessages(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            return List.of();
        }
        int maxTurns = Math.max(1, agentProperties.getMemoryMaxTurns());
        List<ChatMessageDO> recentDesc = messageMapper.selectRecentDialogMessages(sessionId, maxTurns * 2);
        if (recentDesc == null || recentDesc.isEmpty()) {
            return List.of();
        }
        List<ChatMessageDO> ordered = new ArrayList<>(recentDesc);
        Collections.reverse(ordered);

        List<ChatMessage> history = new ArrayList<>(ordered.size());
        for (ChatMessageDO msg : ordered) {
            if (!StringUtils.hasText(msg.getContent())) {
                continue;
            }
            if ("user".equals(msg.getRole())) {
                history.add(ChatMessage.user(msg.getContent()));
            } else if ("assistant".equals(msg.getRole())) {
                history.add(ChatMessage.assistant(msg.getContent()));
            }
        }
        return history;
    }

    public void saveUserMessage(String sessionId, String content) {
        if (!StringUtils.hasText(sessionId) || !StringUtils.hasText(content)) {
            return;
        }
        messageMapper.insert(ChatMessageDO.builder()
                .sessionId(sessionId)
                .role("user")
                .content(content)
                .build());
        sessionMapper.touchUpdateTime(sessionId);
    }

    public void saveAssistantMessage(String sessionId, String content, List<Map<String, Object>> toolCallLogs) {
        saveAssistantMessage(sessionId, content, toolCallLogs, null);
    }

    public void saveAssistantMessage(String sessionId,
                                     String content,
                                     List<Map<String, Object>> toolCallLogs,
                                     Object citations) {
        if (!StringUtils.hasText(sessionId) || !StringUtils.hasText(content)) {
            return;
        }
        String toolCallsJson = null;
        if (toolCallLogs != null && !toolCallLogs.isEmpty()) {
            try {
                toolCallsJson = objectMapper.writeValueAsString(toolCallLogs);
            } catch (JsonProcessingException ex) {
                log.warn("Failed to serialize toolCallLogs for session={}", sessionId);
            }
        }
        String citationsJson = null;
        if (citations != null && (!(citations instanceof List<?> list) || !list.isEmpty())) {
            try {
                citationsJson = objectMapper.writeValueAsString(citations);
            } catch (JsonProcessingException ex) {
                log.warn("Failed to serialize citations for session={}", sessionId);
            }
        }
        messageMapper.insert(ChatMessageDO.builder()
                .sessionId(sessionId)
                .role("assistant")
                .content(content)
                .citationsJson(citationsJson)
                .toolCallsJson(toolCallsJson)
                .build());
        sessionMapper.touchUpdateTime(sessionId);
    }

    public List<ChatSessionResp> listUserSessions(UserInfo userInfo) {
        requireIdentity(userInfo);
        List<ChatSessionDO> rows = sessionMapper.selectList(new LambdaQueryWrapper<ChatSessionDO>()
                .eq(ChatSessionDO::getUserId, userInfo.getUserId())
                .eq(ChatSessionDO::getRoleType, userInfo.getRole().name())
                .orderByDesc(ChatSessionDO::getUpdateTime)
                .last("LIMIT " + MAX_SESSION_LIST));
        return rows.stream().map(row -> ChatSessionResp.builder()
                .sessionId(row.getId())
                .roleType(row.getRoleType())
                .title(row.getTitle())
                .createTime(row.getCreateTime())
                .updateTime(row.getUpdateTime())
                .build()).toList();
    }

    public List<ChatMessageResp> listSessionMessages(String sessionId, UserInfo userInfo) {
        requireIdentity(userInfo);
        ChatSessionDO session = sessionMapper.selectById(sessionId);
        if (session == null) {
            throw new ServiceException(AiErrorCode.AI_SESSION_NOT_FOUND);
        }
        verifySessionOwnership(session, userInfo);

        List<ChatMessageDO> rows = messageMapper.selectMessagesAsc(sessionId, MAX_MESSAGE_LIST);
        return rows.stream().map(row -> ChatMessageResp.builder()
                .id(row.getId() != null ? String.valueOf(row.getId()) : null)
                .role(row.getRole())
                .content(row.getContent())
                .citations(parseJsonSafely(row.getCitationsJson()))
                .toolCalls(parseJsonSafely(row.getToolCallsJson()))
                .createTime(row.getCreateTime())
                .build()).toList();
    }

    private JsonNode parseJsonSafely(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception ex) {
            return null;
        }
    }

    private static boolean isPersistableUser(UserInfo userInfo) {
        return userInfo != null && userInfo.getRole() != null && userInfo.getUserId() != null;
    }

    private static void requireIdentity(UserInfo userInfo) {
        if (!isPersistableUser(userInfo)) {
            throw new ClientException(AiErrorCode.AI_IDENTITY_INCOMPLETE);
        }
    }

    private static void verifySessionOwnership(ChatSessionDO session, UserInfo userInfo) {
        boolean sameUser = Objects.equals(session.getUserId(), userInfo.getUserId());
        boolean sameRole = Objects.equals(session.getRoleType(), userInfo.getRole().name());
        if (!sameUser || !sameRole) {
            throw new ClientException(AiErrorCode.AI_SESSION_FORBIDDEN);
        }
    }

    private static String buildSessionTitle(String firstMessage) {
        if (!StringUtils.hasText(firstMessage)) {
            return "新对话";
        }
        String trimmed = firstMessage.trim().replaceAll("\\s+", " ");
        return trimmed.length() > MAX_TITLE_LENGTH
                ? trimmed.substring(0, MAX_TITLE_LENGTH)
                : trimmed;
    }
}
