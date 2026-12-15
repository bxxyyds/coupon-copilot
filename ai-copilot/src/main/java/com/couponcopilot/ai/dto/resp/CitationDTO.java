package com.couponcopilot.ai.dto.resp;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 知识库引用溯源 DTO（通过 SSE citation 事件推送，并持久化到 t_chat_message.citations_json）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CitationDTO {

    /**
     * 展示角标序号（从 1 开始，对应回答中的 [1]、[2]）。
     */
    private int index;

    private String chunkId;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long docId;

    private String docName;

    private String sectionTitle;

    private String snippet;

    private double score;
}
