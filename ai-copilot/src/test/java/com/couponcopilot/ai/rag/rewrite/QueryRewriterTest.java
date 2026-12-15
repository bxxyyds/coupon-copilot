package com.couponcopilot.ai.rag.rewrite;

import com.couponcopilot.ai.config.AiRagProperties;
import com.couponcopilot.ai.llm.ChatMessage;
import com.couponcopilot.ai.llm.LlmClient;
import com.couponcopilot.ai.llm.LlmStreamHandler;
import com.couponcopilot.ai.llm.LlmStreamRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QueryRewriterTest {

    @Mock
    private LlmClient llmClient;

    private AiRagProperties properties;
    private QueryRewriter rewriter;

    @BeforeEach
    void setUp() {
        properties = new AiRagProperties();
        properties.setRewriteEnabled(true);
        properties.setRewriteTimeoutSeconds(1);
        rewriter = new QueryRewriter(properties, llmClient);
    }

    @Test
    void shouldSkipRewriteOnFirstTurnWithNoHistory() {
        String result = rewriter.rewrite("满减券和折扣券能叠加吗？", List.of());

        assertThat(result).isEqualTo("满减券和折扣券能叠加吗？");
        verify(llmClient, never()).streamChat(any(), any());
    }

    @Test
    void shouldRewriteCoreferenceQuestionAndCleanPrefixAndQuotes() {
        when(llmClient.streamChat(any(LlmStreamRequest.class), any(LlmStreamHandler.class))).thenAnswer(inv -> {
            LlmStreamHandler handler = inv.getArgument(1);
            handler.onDelta("改写后问题：“满减券订单退款后会退回用户卡包吗？”\n额外说明行");
            handler.onComplete();
            return (Runnable) () -> {};
        });

        List<ChatMessage> history = List.of(
                ChatMessage.user("满减券的规则是什么？"),
                ChatMessage.assistant("满减券要求门槛严格大于减免额。")
        );
        String result = rewriter.rewrite("那它退款后会退回卡包吗？", history);

        assertThat(result).isEqualTo("满减券订单退款后会退回用户卡包吗？");
    }

    @Test
    void shouldFallbackToRawQueryWhenLlmErrors() {
        when(llmClient.streamChat(any(LlmStreamRequest.class), any(LlmStreamHandler.class))).thenAnswer(inv -> {
            LlmStreamHandler handler = inv.getArgument(1);
            handler.onError("C000104", "upstream error");
            return (Runnable) () -> {};
        });

        List<ChatMessage> history = List.of(ChatMessage.user("HITL 确认卡片是什么？"));
        String result = rewriter.rewrite("这个卡片多久过期？", history);

        assertThat(result).isEqualTo("这个卡片多久过期？");
    }

    @Test
    void shouldCancelAndFallbackWhenRewriteTimesOut() {
        AtomicBoolean cancelled = new AtomicBoolean(false);
        when(llmClient.streamChat(any(LlmStreamRequest.class), any(LlmStreamHandler.class))).thenReturn(
                () -> cancelled.set(true));

        List<ChatMessage> history = List.of(ChatMessage.user("紧急下线模板后状态是什么？"));
        String result = rewriter.rewrite("那已领的会收回吗？", history);

        assertThat(result).isEqualTo("那已领的会收回吗？");
        assertThat(cancelled.get()).isTrue();
    }
}
