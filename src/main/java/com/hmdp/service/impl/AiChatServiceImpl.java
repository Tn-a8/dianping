package com.hmdp.service.impl;

import cn.hutool.core.util.StrUtil;
import com.hmdp.config.MaxKbProperties;
import com.hmdp.dto.AiChatRequest;
import com.hmdp.dto.AiChatResponse;
import com.hmdp.dto.Result;
import com.hmdp.service.IAiChatService;
import com.hmdp.utils.MaxKbClient;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import javax.annotation.PreDestroy;
import javax.annotation.Resource;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * AI 探店助手业务实现：负责入参校验、单用户限流、Redis 会话管理、SSE 流式转发与优雅降级
 */
@Slf4j
@Service
public class AiChatServiceImpl implements IAiChatService {

    private static final int MAX_MESSAGE_LENGTH = 1000;
    private static final String DEGRADE_MSG = "AI 助手暂不可用，请稍后再试";
    private static final String RATE_LIMIT_MSG = "提问过于频繁，请稍后再试";
    private static final String BUSY_MSG = "AI 助手当前请求较多，请稍后再试";

    @Resource
    private MaxKbProperties maxKbProperties;

    @Resource
    private MaxKbClient maxKbClient;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 专用于 SSE 流式读取与转发的有界线程池，避免并发流式请求拖垮 Tomcat 线程或压垮本地 Ollama
     */
    private final ExecutorService sseExecutor = new ThreadPoolExecutor(
            4,
            8,
            60L,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32),
            new ThreadFactory() {
                private final AtomicInteger counter = new AtomicInteger(1);

                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "ai-sse-" + counter.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                }
            },
            new ThreadPoolExecutor.AbortPolicy()
    );

    @PreDestroy
    public void shutdownExecutor() {
        sseExecutor.shutdown();
    }

    @Override
    public Result chat(AiChatRequest request) {
        String validationError = validateRequestAndAvailability(request);
        if (validationError != null) {
            return Result.fail(validationError);
        }

        Long userId = UserHolder.getUser().getId();
        if (!tryAcquireRateLimit(userId)) {
            return Result.fail(RATE_LIMIT_MSG);
        }

        String question = request.getMessage().trim();
        boolean reChat = Boolean.TRUE.equals(request.getReChat());

        try {
            String chatId = getOrCreateChatId(userId);
            String answer;
            try {
                answer = maxKbClient.chatSync(chatId, question, reChat);
            } catch (MaxKbClient.MaxKbException e) {
                if (!e.isSessionInvalid()) {
                    throw e;
                }
                // 缓存会话失效时自动重建并重试一次
                log.info("用户 {} 的 MaxKB 会话 {} 已失效，自动重建会话重试", userId, chatId);
                chatId = recreateChatId(userId);
                answer = maxKbClient.chatSync(chatId, question, reChat);
            }
            refreshSessionTtl(userId);
            return Result.ok(new AiChatResponse(chatId, answer));
        } catch (MaxKbClient.MaxKbException e) {
            log.warn("用户 {} 调用 MaxKB 同步问答失败，执行降级: {}", userId, e.getMessage());
            return Result.fail(DEGRADE_MSG);
        } catch (Exception e) {
            log.error("用户 {} 调用 AI 同步问答发生异常，执行降级", userId, e);
            return Result.fail(DEGRADE_MSG);
        }
    }

    @Override
    public SseEmitter chatStream(AiChatRequest request) {
        // 1. 在主线程完成所有同步校验与 ThreadLocal 用户读取，再进入异步流式线程
        String validationError = validateRequestAndAvailability(request);
        if (validationError != null) {
            return createImmediateErrorEmitter(validationError);
        }

        Long userId = UserHolder.getUser().getId();
        if (!tryAcquireRateLimit(userId)) {
            return createImmediateErrorEmitter(RATE_LIMIT_MSG);
        }

        String question = request.getMessage().trim();
        boolean reChat = Boolean.TRUE.equals(request.getReChat());

        long emitterTimeout = Math.max(maxKbProperties.getReadTimeoutMs(), 10_000) + 10_000L;
        SseEmitter emitter = new SseEmitter(emitterTimeout);
        AtomicBoolean finished = new AtomicBoolean(false);

        emitter.onCompletion(() -> finished.set(true));
        emitter.onTimeout(() -> {
            if (finished.compareAndSet(false, true)) {
                log.warn("用户 {} 的 AI 流式请求超时", userId);
                emitter.complete();
            }
        });
        emitter.onError(ex -> {
            finished.set(true);
            log.debug("用户 {} 的 AI 流式连接已关闭: {}", userId, ex.getMessage());
        });

        try {
            sseExecutor.execute(() -> streamTask(userId, question, reChat, emitter, finished));
        } catch (RejectedExecutionException e) {
            log.warn("AI 流式线程池已满，拒绝用户 {} 的请求", userId);
            sendErrorAndComplete(emitter, finished, BUSY_MSG);
        }

        return emitter;
    }

    @Override
    public Result resetSession() {
        Long userId = UserHolder.getUser().getId();
        stringRedisTemplate.delete(RedisConstants.AI_CHAT_SESSION_KEY + userId);
        return Result.ok();
    }

    /**
     * 异步消费 MaxKB SSE 流并透传至前端 SseEmitter
     */
    private void streamTask(Long userId, String question, boolean reChat,
                            SseEmitter emitter, AtomicBoolean finished) {
        AtomicBoolean sentAnyChunk = new AtomicBoolean(false);
        try {
            String chatId = getOrCreateChatId(userId);
            try {
                executeStreamAndForward(chatId, question, reChat, emitter, finished, sentAnyChunk);
            } catch (MaxKbClient.MaxKbException e) {
                if (!e.isSessionInvalid() || sentAnyChunk.get()) {
                    throw e;
                }
                log.info("用户 {} 的 MaxKB 流式会话 {} 已失效，自动重建会话重试", userId, chatId);
                chatId = recreateChatId(userId);
                executeStreamAndForward(chatId, question, reChat, emitter, finished, sentAnyChunk);
            }

            refreshSessionTtl(userId);
            sendDoneAndComplete(emitter, finished, chatId);
        } catch (ClientDisconnectedException e) {
            finished.set(true);
            log.debug("用户 {} 主动断开 AI SSE 连接", userId);
        } catch (MaxKbClient.MaxKbException e) {
            log.warn("用户 {} 调用 MaxKB 流式问答失败，执行降级: {}", userId, e.getMessage());
            sendErrorAndComplete(emitter, finished, DEGRADE_MSG);
        } catch (Exception e) {
            log.error("用户 {} 调用 AI 流式问答发生异常，执行降级", userId, e);
            sendErrorAndComplete(emitter, finished, DEGRADE_MSG);
        }
    }

    private void executeStreamAndForward(String chatId, String question, boolean reChat,
                                         SseEmitter emitter, AtomicBoolean finished,
                                         AtomicBoolean sentAnyChunk) {
        maxKbClient.chatStream(chatId, question, reChat, delta -> {
            if (finished.get()) {
                throw new ClientDisconnectedException();
            }
            Map<String, Object> data = new HashMap<>(4);
            data.put("chatId", chatId);
            data.put("content", delta);
            data.put("isEnd", false);
            try {
                emitter.send(SseEmitter.event().name("message").data(data));
                sentAnyChunk.set(true);
            } catch (IOException | IllegalStateException e) {
                throw new ClientDisconnectedException();
            }
        });
    }

    private String validateRequestAndAvailability(AiChatRequest request) {
        if (request == null || StrUtil.isBlank(request.getMessage())) {
            return "问题内容不能为空";
        }
        if (request.getMessage().trim().length() > MAX_MESSAGE_LENGTH) {
            return "问题内容不能超过" + MAX_MESSAGE_LENGTH + "字";
        }
        if (!maxKbProperties.isEnabled()
                || StrUtil.isBlank(maxKbProperties.getApiKey())
                || StrUtil.isBlank(maxKbProperties.getApplicationId())) {
            log.warn("MaxKB 未启用或缺少 applicationId/apiKey 配置，执行降级");
            return DEGRADE_MSG;
        }
        return null;
    }

    private boolean tryAcquireRateLimit(Long userId) {
        int limit = maxKbProperties.getRateLimitPerMinute();
        if (limit <= 0) {
            return true;
        }
        String key = RedisConstants.AI_RATE_LIMIT_KEY + userId;
        Long count = stringRedisTemplate.opsForValue().increment(key);
        if (count == null) {
            return true;
        }
        // 首次递增或兜底检测到无过期时间时设置 60 秒窗口
        if (count == 1L) {
            stringRedisTemplate.expire(key, RedisConstants.AI_RATE_LIMIT_TTL, TimeUnit.SECONDS);
        } else {
            Long ttl = stringRedisTemplate.getExpire(key, TimeUnit.SECONDS);
            if (ttl != null && ttl == -1L) {
                stringRedisTemplate.expire(key, RedisConstants.AI_RATE_LIMIT_TTL, TimeUnit.SECONDS);
            }
        }
        return count <= limit;
    }

    private String getOrCreateChatId(Long userId) {
        String key = RedisConstants.AI_CHAT_SESSION_KEY + userId;
        String cached = stringRedisTemplate.opsForValue().get(key);
        if (StrUtil.isNotBlank(cached)) {
            return cached;
        }
        return createAndCacheChatId(key);
    }

    private String recreateChatId(Long userId) {
        String key = RedisConstants.AI_CHAT_SESSION_KEY + userId;
        stringRedisTemplate.delete(key);
        return createAndCacheChatId(key);
    }

    private String createAndCacheChatId(String key) {
        String chatId = maxKbClient.openChatSession();
        long ttlMinutes = maxKbProperties.getSessionTtlMinutes() > 0
                ? maxKbProperties.getSessionTtlMinutes()
                : RedisConstants.AI_CHAT_SESSION_TTL;
        stringRedisTemplate.opsForValue().set(key, chatId, ttlMinutes, TimeUnit.MINUTES);
        return chatId;
    }

    private void refreshSessionTtl(Long userId) {
        String key = RedisConstants.AI_CHAT_SESSION_KEY + userId;
        long ttlMinutes = maxKbProperties.getSessionTtlMinutes() > 0
                ? maxKbProperties.getSessionTtlMinutes()
                : RedisConstants.AI_CHAT_SESSION_TTL;
        stringRedisTemplate.expire(key, ttlMinutes, TimeUnit.MINUTES);
    }

    private SseEmitter createImmediateErrorEmitter(String errorMsg) {
        SseEmitter emitter = new SseEmitter(5000L);
        AtomicBoolean finished = new AtomicBoolean(false);
        sendErrorAndComplete(emitter, finished, errorMsg);
        return emitter;
    }

    private void sendDoneAndComplete(SseEmitter emitter, AtomicBoolean finished, String chatId) {
        if (!finished.compareAndSet(false, true)) {
            return;
        }
        Map<String, Object> doneData = new HashMap<>(2);
        doneData.put("chatId", chatId);
        doneData.put("isEnd", true);
        try {
            emitter.send(SseEmitter.event().name("done").data(doneData));
        } catch (IOException | IllegalStateException e) {
            log.debug("发送 SSE done 事件失败（连接可能已关闭）: {}", e.getMessage());
        } finally {
            emitter.complete();
        }
    }

    private void sendErrorAndComplete(SseEmitter emitter, AtomicBoolean finished, String errorMsg) {
        if (!finished.compareAndSet(false, true)) {
            return;
        }
        try {
            emitter.send(SseEmitter.event()
                    .name("error")
                    .data(Collections.singletonMap("errorMsg", errorMsg)));
        } catch (IOException | IllegalStateException e) {
            log.debug("发送 SSE error 事件失败（连接可能已关闭）: {}", e.getMessage());
        } finally {
            // 始终正常 complete，避免 completeWithError 触发 WebExceptionAdvice 对 text/event-stream 二次写 JSON
            emitter.complete();
        }
    }

    private static class ClientDisconnectedException extends RuntimeException {
    }
}
