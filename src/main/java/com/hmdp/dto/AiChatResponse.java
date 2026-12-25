package com.hmdp.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * AI 探店助手同步对话响应结果
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AiChatResponse {

    /**
     * MaxKB 会话 ID
     */
    private String chatId;

    /**
     * AI 生成的完整回答文本
     */
    private String answer;
}
