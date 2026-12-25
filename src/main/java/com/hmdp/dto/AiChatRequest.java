package com.hmdp.dto;

import lombok.Data;

/**
 * AI 探店助手对话请求入参
 */
@Data
public class AiChatRequest {

    /**
     * 用户提问内容
     */
    private String message;

    /**
     * 是否要求大模型重新生成回答，默认 false
     */
    private Boolean reChat;
}
