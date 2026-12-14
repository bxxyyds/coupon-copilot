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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiActionConfirmServiceTest {

    @Mock
    private AiActionConfirmMapper confirmMapper;

    private AgentTool mockWriteTool;
    private AiActionConfirmService confirmService;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        mockWriteTool = mock(AgentTool.class);
        when(mockWriteTool.name()).thenReturn("increase_coupon_stock");

        ToolRegistry registry = new ToolRegistry(List.of(mockWriteTool));
        AiAgentProperties props = new AiAgentProperties();
        props.setConfirmExpireMinutes(5);
        confirmService = new AiActionConfirmService(confirmMapper, registry, props, objectMapper);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void shouldConfirmAndExecutePersistedArgumentsOnlyOnceOnDoubleClick() {
        UserContext.set(UserInfo.builder().role(UserRole.MERCHANT).shopId(1001L).userId(2001L).build());

        AiActionConfirmDO pending = buildPendingRecord(100L, LocalDateTime.now().plusMinutes(5));
        AiActionConfirmDO executed = buildPendingRecord(100L, LocalDateTime.now().plusMinutes(5));
        executed.setStatus(AiActionConfirmDO.STATUS_EXECUTED);
        executed.setResultJson("{\"code\":\"0\",\"data\":{\"stock\":600}}");

        // 第 1 次点击：PENDING -> CAS 成功 -> 执行写工具 -> 标记 EXECUTED
        // 第 2 次点击：查到已 EXECUTED -> 直接幂等返回，不再执行写工具
        when(confirmMapper.selectById(100L)).thenReturn(pending, executed);
        when(confirmMapper.casMarkExecuting(eq(100L), any(LocalDateTime.class))).thenReturn(1);
        when(mockWriteTool.allowedRoles()).thenReturn(Set.of(UserRole.MERCHANT));
        when(mockWriteTool.execute(any(JsonNode.class), any(ToolExecutionContext.class)))
                .thenReturn("{\"code\":\"0\",\"data\":{\"stock\":600}}");

        AiActionConfirmResp first = confirmService.confirmAction(100L);
        AiActionConfirmResp second = confirmService.confirmAction(100L);

        assertEquals(AiActionConfirmDO.STATUS_EXECUTED, first.getStatus());
        assertFalse(first.isDuplicate());
        assertEquals(600, first.getResult().path("data").path("stock").asInt());

        assertEquals(AiActionConfirmDO.STATUS_EXECUTED, second.getStatus());
        assertTrue(second.isDuplicate());

        // 关键断言：连点两次，下游写工具严格只执行 1 次，且携带落库 idempotentKey
        ArgumentCaptor<ToolExecutionContext> ctxCaptor = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(mockWriteTool, times(1)).execute(any(JsonNode.class), ctxCaptor.capture());
        assertEquals("hitl-key-100", ctxCaptor.getValue().getIdempotentKey());
        verify(confirmMapper, times(1)).markFinished(eq(100L), eq(AiActionConfirmDO.STATUS_EXECUTED), any());
    }

    @Test
    void shouldRejectConfirmWhenActionExpired() {
        UserContext.set(UserInfo.builder().role(UserRole.MERCHANT).shopId(1001L).userId(2001L).build());

        AiActionConfirmDO expired = buildPendingRecord(101L, LocalDateTime.now().minusSeconds(10));
        when(confirmMapper.selectById(101L)).thenReturn(expired);

        ServiceException ex = assertThrows(ServiceException.class, () -> confirmService.confirmAction(101L));
        assertEquals(AiErrorCode.AI_ACTION_EXPIRED.code(), ex.getErrorCode());
        verify(confirmMapper, times(1)).casMarkExpired(eq(101L), any(LocalDateTime.class));
        verify(mockWriteTool, never()).execute(any(), any());
    }

    @Test
    void shouldBlockCrossUserOrCrossShopConfirm() {
        // 发起人是 shop 1001 / user 2001，尝试确认的是另一商家 user 9999
        UserContext.set(UserInfo.builder().role(UserRole.MERCHANT).shopId(9999L).userId(9999L).build());

        AiActionConfirmDO pending = buildPendingRecord(102L, LocalDateTime.now().plusMinutes(5));
        when(confirmMapper.selectById(102L)).thenReturn(pending);

        ClientException ex = assertThrows(ClientException.class, () -> confirmService.confirmAction(102L));
        assertEquals(AiErrorCode.AI_ACTION_FORBIDDEN.code(), ex.getErrorCode());
        verify(confirmMapper, never()).casMarkExecuting(any(), any());
        verify(mockWriteTool, never()).execute(any(), any());
    }

    @Test
    void shouldMarkRejectedOnRejectAction() {
        UserContext.set(UserInfo.builder().role(UserRole.MERCHANT).shopId(1001L).userId(2001L).build());

        AiActionConfirmDO pending = buildPendingRecord(103L, LocalDateTime.now().plusMinutes(5));
        when(confirmMapper.selectById(103L)).thenReturn(pending);
        when(confirmMapper.casMarkRejected(103L)).thenReturn(1);

        AiActionConfirmResp resp = confirmService.rejectAction(103L);
        assertEquals(AiActionConfirmDO.STATUS_REJECTED, resp.getStatus());
        assertFalse(resp.isDuplicate());
    }

    private static AiActionConfirmDO buildPendingRecord(Long id, LocalDateTime expireTime) {
        return AiActionConfirmDO.builder()
                .id(id)
                .sessionId("sess-1")
                .userId(2001L)
                .shopId(1001L)
                .roleType(UserRole.MERCHANT.name())
                .toolName("increase_coupon_stock")
                .argumentsJson("{\"templateId\":123,\"delta\":500}")
                .summaryText("确认为模板 123 增发 500 张库存？")
                .idempotentKey("hitl-key-" + id)
                .status(AiActionConfirmDO.STATUS_PENDING)
                .expireTime(expireTime)
                .build();
    }
}
