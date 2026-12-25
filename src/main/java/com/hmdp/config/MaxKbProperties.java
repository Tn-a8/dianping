package com.hmdp.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * MaxKB AI 助手接入配置属性
 */
@Data
@Component
@ConfigurationProperties(prefix = "hmdp.ai.maxkb")
public class MaxKbProperties {

    /**
     * 是否启用 MaxKB AI 助手（关闭时接口直接降级返回提示）
     */
    private boolean enabled = true;

    /**
     * MaxKB 服务基础地址（例如 http://127.0.0.1:18080）
     */
    private String baseUrl = "http://127.0.0.1:18080";

    /**
     * MaxKB 目标应用 ID
     */
    private String applicationId;

    /**
     * MaxKB 应用 API Key，建议通过环境变量 MAXKB_API_KEY 注入
     */
    private String apiKey;

    /**
     * Authorization 请求头前缀，MaxKB v3 默认为 "Bearer "
     */
    private String authPrefix = "Bearer ";

    /**
     * 打开会话接口路径模板
     */
    private String openPath = "/chat/api/v3/application/{applicationId}/open";

    /**
     * 发送对话消息接口路径模板
     */
    private String chatPath = "/chat/api/v3/application/{applicationId}/chat/{chatId}/chat_message";

    /**
     * HTTP 连接超时时间（毫秒）
     */
    private int connectTimeoutMs = 5000;

    /**
     * HTTP 读取超时时间（毫秒）
     */
    private int readTimeoutMs = 90000;

    /**
     * 单用户每分钟最大提问次数
     */
    private int rateLimitPerMinute = 10;

    /**
     * Redis 中会话 chat_id 的滑动有效期（分钟）
     */
    private long sessionTtlMinutes = 30L;
}
