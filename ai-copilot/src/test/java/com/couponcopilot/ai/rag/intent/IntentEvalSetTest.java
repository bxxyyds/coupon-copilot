package com.couponcopilot.ai.rag.intent;

import com.couponcopilot.ai.llm.ChatMessage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 基于 docs/eval/rag-eval-set.json 全部 30 题的意图粗分流自动化回归门禁测试。
 */
class IntentEvalSetTest {

    private final IntentRouter intentRouter = new IntentRouter();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void shouldAchieve100PercentIntentAccuracyOn30QuestionEvalSet() throws Exception {
        Path evalPath = Path.of("..", "docs", "eval", "rag-eval-set.json");
        if (!Files.exists(evalPath)) {
            evalPath = Path.of("docs", "eval", "rag-eval-set.json");
        }
        assertThat(evalPath).exists();

        JsonNode root = objectMapper.readTree(Files.readString(evalPath));
        JsonNode items = root.path("items");
        assertThat(items.isArray()).isTrue();
        assertThat(items.size()).isEqualTo(30);

        List<String> mismatches = new ArrayList<>();
        for (JsonNode item : items) {
            String id = item.path("id").asText();
            String expected = item.path("expectedIntent").asText();
            String question = item.path("question").asText();
            List<ChatMessage> history = new ArrayList<>();
            for (JsonNode h : item.path("history")) {
                String role = h.path("role").asText();
                String content = h.path("content").asText();
                history.add("user".equals(role) ? ChatMessage.user(content) : ChatMessage.assistant(content));
            }
            ChatIntent actual = intentRouter.route(question, history);
            if (!expected.equals(actual.name())) {
                mismatches.add(id + ": expected=" + expected + ", actual=" + actual + ", q=" + question);
            }
        }

        assertThat(mismatches)
                .withFailMessage("Intent routing mismatches: %s", mismatches)
                .isEmpty();
    }
}
