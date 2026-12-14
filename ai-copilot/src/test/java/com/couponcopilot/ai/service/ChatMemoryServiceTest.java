package com.couponcopilot.ai.service;

import com.couponcopilot.ai.config.AiAgentProperties;
import com.couponcopilot.ai.dao.entity.ChatMessageDO;
import com.couponcopilot.ai.dao.entity.ChatSessionDO;
import com.couponcopilot.ai.dao.mapper.ChatMessageMapper;
import com.couponcopilot.ai.dao.mapper.ChatSessionMapper;
import com.couponcopilot.ai.errorcode.AiErrorCode;
import com.couponcopilot.ai.llm.ChatMessage;
import com.couponcopilot.common.context.UserInfo;
import com.couponcopilot.common.context.UserRole;
import com.couponcopilot.common.exception.ClientException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatMemoryServiceTest {

    @Mock
    private ChatSessionMapper sessionMapper;

    @Mock
    private ChatMessageMapper messageMapper;

    private ChatMemoryService chatMemoryService;

    @BeforeEach
    void setUp() {
        AiAgentProperties props = new AiAgentProperties();
        props.setMemoryMaxTurns(2);
        chatMemoryService = new ChatMemoryService(sessionMapper, messageMapper, props, new ObjectMapper());
    }

    @Test
    void shouldCreateNewSessionAndTruncateTitle() {
        when(sessionMapper.selectById("sess-new")).thenReturn(null);
        UserInfo merchant = UserInfo.builder().role(UserRole.MERCHANT).userId(2001L).shopId(1001L).build();

        boolean enabled = chatMemoryService.ensureSession("sess-new", merchant,
                "请帮我检查一下双十二大促期间店铺里所有快要卖光的满减优惠券并准备补货方案");
        assertTrue(enabled);

        ArgumentCaptor<ChatSessionDO> captor = ArgumentCaptor.forClass(ChatSessionDO.class);
        verify(sessionMapper, times(1)).insert(captor.capture());
        assertEquals("sess-new", captor.getValue().getId());
        assertEquals(2001L, captor.getValue().getUserId());
        assertEquals("MERCHANT", captor.getValue().getRoleType());
        assertEquals(30, captor.getValue().getTitle().length());
    }

    @Test
    void shouldBlockCrossUserOrCrossRoleSessionAccess() {
        when(sessionMapper.selectById("sess-owned")).thenReturn(ChatSessionDO.builder()
                .id("sess-owned")
                .userId(2001L)
                .roleType("MERCHANT")
                .build());

        UserInfo otherUser = UserInfo.builder().role(UserRole.MERCHANT).userId(9999L).shopId(1001L).build();
        ClientException ex1 = assertThrows(ClientException.class,
                () -> chatMemoryService.ensureSession("sess-owned", otherUser, "hi"));
        assertEquals(AiErrorCode.AI_SESSION_FORBIDDEN.code(), ex1.getErrorCode());

        UserInfo sameUserWrongRole = UserInfo.builder().role(UserRole.CUSTOMER).userId(2001L).build();
        ClientException ex2 = assertThrows(ClientException.class,
                () -> chatMemoryService.ensureSession("sess-owned", sameUserWrongRole, "hi"));
        assertEquals(AiErrorCode.AI_SESSION_FORBIDDEN.code(), ex2.getErrorCode());
    }

    @Test
    void shouldDisablePersistenceForAnonymousUser() {
        assertFalse(chatMemoryService.ensureSession("sess-anon", null, "hello"));
    }

    @Test
    void shouldLoadRecentMessagesInChronologicalOrder() {
        // Mapper 按 id DESC 返回（最新在前），Service 应反转为时间正序
        when(messageMapper.selectRecentDialogMessages("sess-1", 4)).thenReturn(List.of(
                ChatMessageDO.builder().id(4L).role("assistant").content("请问要补多少张？").build(),
                ChatMessageDO.builder().id(3L).role("user").content("给模板123补库存").build(),
                ChatMessageDO.builder().id(2L).role("assistant").content("你好商家").build(),
                ChatMessageDO.builder().id(1L).role("user").content("你好").build()
        ));

        List<ChatMessage> history = chatMemoryService.loadRecentMessages("sess-1");
        assertEquals(4, history.size());
        assertEquals("user", history.get(0).getRole());
        assertEquals("你好", history.get(0).getContent());
        assertEquals("assistant", history.get(3).getRole());
        assertEquals("请问要补多少张？", history.get(3).getContent());
    }

    @Test
    void shouldSaveAssistantMessageWithToolCallLogs() {
        chatMemoryService.saveAssistantMessage("sess-1", "已生成确认卡片",
                List.of(Map.of("toolName", "increase_coupon_stock", "status", "pending_confirm")));

        ArgumentCaptor<ChatMessageDO> captor = ArgumentCaptor.forClass(ChatMessageDO.class);
        verify(messageMapper, times(1)).insert(captor.capture());
        assertEquals("assistant", captor.getValue().getRole());
        assertTrue(captor.getValue().getToolCallsJson().contains("increase_coupon_stock"));
        verify(sessionMapper, times(1)).touchUpdateTime("sess-1");
    }
}
