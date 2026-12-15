package com.couponcopilot.ai.rag.rewrite;

import com.couponcopilot.ai.config.AiRagProperties;
import com.couponcopilot.ai.llm.ChatMessage;
import com.couponcopilot.ai.llm.LlmClient;
import com.couponcopilot.ai.llm.LlmStreamHandler;
import com.couponcopilot.ai.llm.LlmStreamRequest;
import com.couponcopilot.ai.llm.ToolCall;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 多轮指代问题改写器（Query Rewrite）：
 * - 单轮首问直接跳过，零额外延迟；
 * - 多轮对话出现代词/省略追问（如“那它退款后会退吗？”）时，结合最近历史改写为语义完整的独立检索句；
 * - 超时、报错或输出异常时自动降级回退原问题，绝不阻断主对话。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QueryRewriter {

    private static final int MAX_REWRITTEN_LENGTH = 120;
    private static final int SHORT_FOLLOWUP_THRESHOLD = 25;

    private static final List<String> COREFERENCE_SIGNALS = List.of(
            "它", "它们", "他", "她", "这个", "那个", "这种", "那种", "这笔", "那笔",
            "该券", "该模板", "这张", "那张", "那它", "那如果", "那已经", "那万一",
            "上述", "前面", "刚才", "前者", "后者", "这时候", "此时"
    );

    private static final String REWRITE_SYSTEM_PROMPT =
            "你是知识库搜索查询改写器。请结合【历史对话】把【最新提问】中的代词或省略主语补全，改写为一句独立、语义完整的中文检索问题。\n"
                    + "硬性要求：\n"
                    + "1. 只要最新提问中出现“它/它们/这个/那个/该/这种/这个卡片/这时候”等指代词或省略主语，必须替换为历史对话中的具体业务实体名（如满减券、HITL 人工确认卡片、优惠券模板等），严禁保留模糊代词。\n"
                    + "2. 只输出改写后的单句问题，不要回答问题本身，不要加任何前缀、引号或解释。\n"
                    + "3. 必须保留原问题中的所有错误码、数字和核心提问意图。";

    private final AiRagProperties ragProperties;
    private final LlmClient llmClient;

    public String rewrite(String userMessage, List<ChatMessage> recentHistory) {
        if (!StringUtils.hasText(userMessage)) {
            return userMessage;
        }
        String raw = userMessage.trim();
        if (!ragProperties.isRewriteEnabled() || recentHistory == null || recentHistory.isEmpty()) {
            return raw;
        }
        if (!needsRewrite(raw)) {
            return raw;
        }

        String prompt = buildUserPrompt(raw, recentHistory);
        LlmStreamRequest req = LlmStreamRequest.builder()
                .messages(List.of(
                        ChatMessage.system(REWRITE_SYSTEM_PROMPT),
                        ChatMessage.user(prompt)))
                .temperature(0.0)
                .maxTokens(80)
                .tools(List.of())
                .build();

        CountDownLatch latch = new CountDownLatch(1);
        StringBuilder output = new StringBuilder();
        AtomicBoolean failed = new AtomicBoolean(false);

        Runnable cancelHandle = llmClient.streamChat(req, new LlmStreamHandler() {
            @Override
            public void onDelta(String content) {
                output.append(content);
            }

            @Override
            public void onToolCalls(List<ToolCall> toolCalls) {
                latch.countDown();
            }

            @Override
            public void onComplete() {
                latch.countDown();
            }

            @Override
            public void onError(String errorCode, String errorMessage) {
                failed.set(true);
                log.warn("Query rewrite LLM error: code={}, msg={}", errorCode, errorMessage);
                latch.countDown();
            }
        });

        int timeoutSec = Math.max(1, ragProperties.getRewriteTimeoutSeconds());
        try {
            boolean finished = latch.await(timeoutSec, TimeUnit.SECONDS);
            if (!finished) {
                cancelHandle.run();
                log.warn("Query rewrite timed out after {}s, fallback to raw query", timeoutSec);
                return raw;
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            cancelHandle.run();
            return raw;
        }

        if (failed.get()) {
            return raw;
        }
        String cleaned = cleanOutput(output.toString());
        if (!StringUtils.hasText(cleaned) || cleaned.length() > MAX_REWRITTEN_LENGTH) {
            return raw;
        }
        return cleaned;
    }

    boolean needsRewrite(String text) {
        for (String signal : COREFERENCE_SIGNALS) {
            if (text.contains(signal)) {
                return true;
            }
        }
        return text.length() <= SHORT_FOLLOWUP_THRESHOLD;
    }

    private String buildUserPrompt(String currentQuestion, List<ChatMessage> recentHistory) {
        int maxHistory = Math.max(2, ragProperties.getRewriteHistoryMessages());
        int fromIndex = Math.max(0, recentHistory.size() - maxHistory);
        StringBuilder sb = new StringBuilder("【历史对话】\n");
        for (int i = fromIndex; i < recentHistory.size(); i++) {
            ChatMessage msg = recentHistory.get(i);
            if (msg == null || !StringUtils.hasText(msg.getContent())) {
                continue;
            }
            String roleLabel = "user".equals(msg.getRole()) ? "用户" : "助手";
            String content = msg.getContent().replaceAll("\\s+", " ").trim();
            if (content.length() > 160) {
                content = content.substring(0, 160) + "...";
            }
            sb.append(roleLabel).append("：").append(content).append('\n');
        }
        sb.append("\n【最新提问】\n").append(currentQuestion);
        return sb.toString();
    }

    static String cleanOutput(String rawOutput) {
        if (!StringUtils.hasText(rawOutput)) {
            return "";
        }
        String s = rawOutput.trim();
        // 只取首行，避免模型附带多余解释行
        int nl = s.indexOf('\n');
        if (nl > 0) {
            s = s.substring(0, nl).trim();
        }
        s = s.replaceFirst("^(改写后[的]?问题|改写结果|检索问题|改写)[:：]\\s*", "");
        if ((s.startsWith("“") && s.endsWith("”"))
                || (s.startsWith("\"") && s.endsWith("\""))
                || (s.startsWith("'") && s.endsWith("'"))) {
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }
}
