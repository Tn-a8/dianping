package com.hmdp.controller;

import com.hmdp.dto.AiChatRequest;
import com.hmdp.dto.Result;
import com.hmdp.service.IAiChatService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import javax.annotation.Resource;

/**
 * AI 探店助手前端控制器
 */
@RestController
@RequestMapping("/ai")
public class AiChatController {

    @Resource
    private IAiChatService aiChatService;

    /**
     * AI 探店助手同步问答
     *
     * @param request 提问请求
     * @return 统一响应结果
     */
    @PostMapping("/chat")
    public Result chat(@RequestBody(required = false) AiChatRequest request) {
        return aiChatService.chat(request);
    }

    /**
     * AI 探店助手 SSE 流式问答
     *
     * @param request 提问请求
     * @return SSE 事件流
     */
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStream(@RequestBody(required = false) AiChatRequest request) {
        return aiChatService.chatStream(request);
    }

    /**
     * 重置当前登录用户的 AI 对话会话
     *
     * @return 统一响应结果
     */
    @DeleteMapping("/chat/session")
    public Result resetSession() {
        return aiChatService.resetSession();
    }
}
