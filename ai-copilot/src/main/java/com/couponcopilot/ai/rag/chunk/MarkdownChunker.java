package com.couponcopilot.ai.rag.chunk;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Markdown 语义分块器：
 * 1. 优先按 # / ## / ### 标题层级切分，保留面包屑式 sectionTitle（便于后续 citation 引用溯源）；
 * 2. 单个小节超过 maxChunkChars 时，按空行段落 + 重叠窗口平滑二次切分，避免截断完整规则。
 */
@Component
public class MarkdownChunker {

    private static final Pattern HEADING_PATTERN = Pattern.compile("^(#{1,6})\\s+(.+?)\\s*$");
    private static final int DEFAULT_MAX_CHUNK_CHARS = 650;
    private static final int DEFAULT_OVERLAP_CHARS = 80;

    public List<DocumentChunk> chunk(String docName, String markdown) {
        return chunk(docName, markdown, DEFAULT_MAX_CHUNK_CHARS, DEFAULT_OVERLAP_CHARS);
    }

    public List<DocumentChunk> chunk(String docName, String markdown, int maxChunkChars, int overlapChars) {
        if (!StringUtils.hasText(markdown)) {
            return List.of();
        }
        int safeMax = Math.max(120, maxChunkChars);
        int safeOverlap = Math.max(0, Math.min(overlapChars, safeMax / 3));

        String normalized = markdown.replace("\r\n", "\n").replace("\r", "\n");
        String[] lines = normalized.split("\n", -1);

        List<SectionBlock> sections = new ArrayList<>();
        String[] headingStack = new String[6];
        String currentTitle = StringUtils.hasText(docName) ? docName : "文档概览";
        StringBuilder currentBody = new StringBuilder();
        boolean inCodeBlock = false;

        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                inCodeBlock = !inCodeBlock;
                currentBody.append(line).append('\n');
                continue;
            }
            if (!inCodeBlock) {
                Matcher matcher = HEADING_PATTERN.matcher(line);
                if (matcher.matches()) {
                    flushSection(sections, currentTitle, currentBody);
                    int level = matcher.group(1).length();
                    String titleText = matcher.group(2).trim();
                    headingStack[level - 1] = titleText;
                    for (int i = level; i < headingStack.length; i++) {
                        headingStack[i] = null;
                    }
                    currentTitle = buildBreadcrumb(headingStack, docName);
                    continue;
                }
            }
            if (!trimmed.equals("---")) {
                currentBody.append(line).append('\n');
            }
        }
        flushSection(sections, currentTitle, currentBody);

        List<DocumentChunk> chunks = new ArrayList<>();
        for (SectionBlock section : sections) {
            List<String> slices = splitIfTooLong(section.body(), safeMax, safeOverlap);
            for (String slice : slices) {
                String fullContent = "【" + section.title() + "】\n" + slice;
                chunks.add(DocumentChunk.builder()
                        .chunkId(UUID.randomUUID().toString())
                        .sectionTitle(section.title())
                        .content(fullContent)
                        .build());
            }
        }
        return chunks;
    }

    private void flushSection(List<SectionBlock> sections, String title, StringBuilder body) {
        String text = body.toString().trim();
        body.setLength(0);
        if (!text.isEmpty()) {
            sections.add(new SectionBlock(title, text));
        }
    }

    private String buildBreadcrumb(String[] headingStack, String docName) {
        List<String> parts = new ArrayList<>();
        for (String h : headingStack) {
            if (StringUtils.hasText(h)) {
                parts.add(h);
            }
        }
        if (parts.isEmpty()) {
            return StringUtils.hasText(docName) ? docName : "文档概览";
        }
        return String.join(" > ", parts);
    }

    private List<String> splitIfTooLong(String text, int maxChars, int overlapChars) {
        if (text.length() <= maxChars) {
            return List.of(text);
        }
        List<String> result = new ArrayList<>();
        String[] paragraphs = text.split("\n\\s*\n");
        StringBuilder buffer = new StringBuilder();

        for (String rawPara : paragraphs) {
            String para = rawPara.trim();
            if (para.isEmpty()) {
                continue;
            }
            if (para.length() > maxChars) {
                if (!buffer.isEmpty()) {
                    result.add(buffer.toString().trim());
                    buffer.setLength(0);
                }
                result.addAll(sliceByWindow(para, maxChars, overlapChars));
                continue;
            }
            if (!buffer.isEmpty() && buffer.length() + 2 + para.length() > maxChars) {
                String completed = buffer.toString().trim();
                result.add(completed);
                buffer.setLength(0);
                if (overlapChars > 0 && completed.length() > overlapChars) {
                    buffer.append(completed.substring(completed.length() - overlapChars)).append('\n');
                }
            }
            if (!buffer.isEmpty()) {
                buffer.append("\n\n");
            }
            buffer.append(para);
        }
        if (!buffer.isEmpty()) {
            result.add(buffer.toString().trim());
        }
        return result;
    }

    private List<String> sliceByWindow(String text, int maxChars, int overlapChars) {
        List<String> slices = new ArrayList<>();
        int start = 0;
        int step = Math.max(1, maxChars - overlapChars);
        while (start < text.length()) {
            int end = Math.min(text.length(), start + maxChars);
            slices.add(text.substring(start, end).trim());
            if (end >= text.length()) {
                break;
            }
            start += step;
        }
        return slices;
    }

    private record SectionBlock(String title, String body) {
    }
}
