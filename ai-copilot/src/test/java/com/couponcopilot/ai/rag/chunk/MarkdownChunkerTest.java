package com.couponcopilot.ai.rag.chunk;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MarkdownChunkerTest {

    private final MarkdownChunker chunker = new MarkdownChunker();

    @Test
    void shouldChunkByMarkdownHeadingsAndPreserveBreadcrumbs() {
        String md = """
                # 优惠券规则
                ## 1. 叠加原则
                ### 1.1 同订单互斥
                同笔订单最多只能核销 1 张优惠券，满减券与折扣券互不叠加。
                ### 1.2 平台券与店铺券
                当前版本店铺券与平台券不支持叠加。
                """;

        List<DocumentChunk> chunks = chunker.chunk("01-rules.md", md);

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).getSectionTitle()).isEqualTo("优惠券规则 > 1. 叠加原则 > 1.1 同订单互斥");
        assertThat(chunks.get(0).getContent()).contains("互不叠加");
        assertThat(chunks.get(1).getSectionTitle()).isEqualTo("优惠券规则 > 1. 叠加原则 > 1.2 平台券与店铺券");
        assertThat(chunks.get(1).getContent()).contains("不支持叠加");
        assertThat(chunks.get(0).getChunkId()).isNotBlank();
    }

    @Test
    void shouldSplitOversizedSectionWithOverlap() {
        String longPara = "满减券规则说明：门槛必须严格大于减免额。".repeat(30);
        String md = "# 规则\n\n" + longPara;

        List<DocumentChunk> chunks = chunker.chunk("long.md", md, 200, 40);

        assertThat(chunks.size()).isGreaterThan(2);
        assertThat(chunks).allSatisfy(c -> {
            assertThat(c.getSectionTitle()).isEqualTo("规则");
            assertThat(c.getContent().length()).isLessThanOrEqualTo(220);
        });
    }

    @Test
    void shouldReturnEmptyForBlankMarkdown() {
        assertThat(chunker.chunk("empty.md", "   \n  ")).isEmpty();
    }
}
