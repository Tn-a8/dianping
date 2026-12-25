package com.hmdp.service;

import com.hmdp.dto.AiChatRequest;
import com.hmdp.dto.Result;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * AI 探店助手服务接口
 */
public interface IAiChatService {

    /**
     * 同步问答
     *
     * @param request 提问请求
     * @return 统一响应结果，成功时 data 为 AiChatResponse
     */
    Result chat(AiChatRequest request);

    /**
     * SSE 流式问答
     *
     * @param request 提问请求
     * @return SSE 事件发射器
     */
    SseEmitter chatStream(AiChatRequest request);

    /**
     * 重置当前登录用户的 AI 对话会话（清除 Redis 中缓存的 chat_id）
     *
     * @return 统一响应结果
     */
    Result resetSession();
}
