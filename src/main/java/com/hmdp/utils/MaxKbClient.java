package com.hmdp.utils;

import cn.hutool.core.util.StrUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmdp.config.MaxKbProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * MaxKB v3 Chat API 客户端封装（弱依赖设计：构造期不发起任何网络建连）
 */
@Slf4j
@Component
public class MaxKbClient {

    private final MaxKbProperties properties;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;

    public MaxKbClient(MaxKbProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.restTemplate = buildRestTemplate(properties);
    }

    /**
     * 打开一个新的 MaxKB 对话会话，返回 chat_id
     *
     * @return MaxKB 会话 ID
     */
    public String openChatSession() {
        String url = buildOpenUrl();
        HttpEntity<Void> entity = new HttpEntity<>(buildHeaders(false));
        try {
            ResponseEntity<byte[]> response = restTemplate.exchange(url, HttpMethod.GET, entity, byte[].class);
            JsonNode root = parseJsonBody(response.getBody());
            validateSuccessCode(root, response.getStatusCodeValue());
            String chatId = root.path("data").asText("");
            if (StrUtil.isBlank(chatId)) {
                throw new MaxKbException("MaxKB 打开会话返回空 chat_id", false);
            }
            return chatId;
        } catch (MaxKbException e) {
            throw e;
        } catch (HttpStatusCodeException e) {
            throw translateHttpException("打开会话", e);
        } catch (ResourceAccessException e) {
            throw new MaxKbException("连接 MaxKB 服务失败: " + e.getMessage(), false, e);
        } catch (RestClientException e) {
            throw new MaxKbException("调用 MaxKB 打开会话异常: " + e.getMessage(), false, e);
        }
    }

    /**
     * 向 MaxKB 发送同步对话请求（stream=false）
     *
     * @param chatId  MaxKB 会话 ID
     * @param message 用户提问文本
     * @param reChat  是否重新生成
     * @return 模型回答正文
     */
    public String chatSync(String chatId, String message, boolean reChat) {
        String url = buildChatUrl(chatId);
        byte[] payload = buildChatPayloadBytes(message, reChat, false);
        HttpEntity<byte[]> entity = new HttpEntity<>(payload, buildHeaders(false));
        try {
            ResponseEntity<byte[]> response = restTemplate.exchange(url, HttpMethod.POST, entity, byte[].class);
            JsonNode root = parseJsonBody(response.getBody());
            validateSuccessCode(root, response.getStatusCodeValue());
            JsonNode dataNode = root.path("data");
            return dataNode.path("content").asText("");
        } catch (MaxKbException e) {
            throw e;
        } catch (HttpStatusCodeException e) {
            throw translateHttpException("同步问答", e);
        } catch (ResourceAccessException e) {
            throw new MaxKbException("连接 MaxKB 服务失败或读取超时: " + e.getMessage(), false, e);
        } catch (RestClientException e) {
            throw new MaxKbException("调用 MaxKB 同步问答异常: " + e.getMessage(), false, e);
        }
    }

    /**
     * 向 MaxKB 发送 SSE 流式对话请求（stream=true），仅将正文 TEXT 增量透传给回调
     *
     * @param chatId  MaxKB 会话 ID
     * @param message 用户提问文本
     * @param reChat  是否重新生成
     * @param onDelta 每次收到正文文本增量时的回调
     */
    public void chatStream(String chatId, String message, boolean reChat, Consumer<String> onDelta) {
        String url = buildChatUrl(chatId);
        byte[] payload = buildChatPayloadBytes(message, reChat, true);
        HttpHeaders headers = buildHeaders(true);
        try {
            restTemplate.execute(
                    url,
                    HttpMethod.POST,
                    (ClientHttpRequest request) -> {
                        request.getHeaders().putAll(headers);
                        request.getBody().write(payload);
                    },
                    (ClientHttpResponse response) -> {
                        handleStreamResponse(response, onDelta);
                        return null;
                    }
            );
        } catch (MaxKbException e) {
            throw e;
        } catch (HttpStatusCodeException e) {
            throw translateHttpException("流式问答", e);
        } catch (ResourceAccessException e) {
            throw new MaxKbException("连接 MaxKB 流式服务失败或读取超时: " + e.getMessage(), false, e);
        } catch (RestClientException e) {
            throw new MaxKbException("调用 MaxKB 流式问答异常: " + e.getMessage(), false, e);
        }
    }

    /**
     * 逐行解析 MaxKB v3 SSE 响应流
     */
    private void handleStreamResponse(ClientHttpResponse response, Consumer<String> onDelta) throws IOException {
        int statusCode = response.getRawStatusCode();
        MediaType contentType = response.getHeaders().getContentType();
        // 若对方直接返回 JSON（例如业务错误 200 + code=500），先按 JSON 解析报错
        if (contentType != null && MediaType.APPLICATION_JSON.isCompatibleWith(contentType)) {
            String raw = readAllText(response);
            JsonNode root = parseJsonText(raw);
            validateSuccessCode(root, statusCode);
            String fallback = root.path("data").path("content").asText("");
            if (StrUtil.isNotEmpty(fallback)) {
                onDelta.accept(fallback);
            }
            return;
        }

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.getBody(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) {
                    continue;
                }
                String data = line.substring(5).trim();
                if (StrUtil.isEmpty(data)) {
                    continue;
                }
                if ("[DONE]".equals(data)) {
                    break;
                }
                JsonNode root = parseJsonText(data);
                // 兼容流中返回业务异常帧
                if (root.has("code") && root.path("code").asInt(200) != 200) {
                    String errMsg = root.path("message").asText("MaxKB 流式返回错误");
                    throw new MaxKbException(errMsg, isSessionInvalidError(statusCode, errMsg));
                }

                JsonNode contentNode = root.path("content");
                if (contentNode.isArray()) {
                    // MaxKB v3 流式响应：content 为事件数组，仅提取 type == TEXT 的增量正文
                    for (JsonNode item : contentNode) {
                        if ("TEXT".equals(item.path("type").asText())) {
                            String delta = item.path("content").asText("");
                            if (StrUtil.isNotEmpty(delta)) {
                                onDelta.accept(delta);
                            }
                        }
                    }
                } else if (contentNode.isTextual()) {
                    String delta = contentNode.asText("");
                    if (StrUtil.isNotEmpty(delta)) {
                        onDelta.accept(delta);
                    }
                }

                if (root.path("is_end").asBoolean(false)) {
                    break;
                }
            }
        }
    }

    private RestTemplate buildRestTemplate(MaxKbProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.getConnectTimeoutMs());
        factory.setReadTimeout(props.getReadTimeoutMs());
        RestTemplate template = new RestTemplate(factory);
        // 显式将 StringHttpMessageConverter 置为 UTF-8，避免 Spring Boot 2.3 默认 ISO-8859-1 中文乱码
        List<HttpMessageConverter<?>> converters = template.getMessageConverters();
        for (int i = 0; i < converters.size(); i++) {
            if (converters.get(i) instanceof StringHttpMessageConverter) {
                converters.set(i, new StringHttpMessageConverter(StandardCharsets.UTF_8));
            }
        }
        return template;
    }

    private HttpHeaders buildHeaders(boolean acceptSse) {
        HttpHeaders headers = new HttpHeaders();
        String prefix = properties.getAuthPrefix() == null ? "" : properties.getAuthPrefix();
        headers.set(HttpHeaders.AUTHORIZATION, prefix + properties.getApiKey());
        headers.setContentType(new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8));
        if (acceptSse) {
            // MaxKB (DRF) 内容协商会拒绝严格的 text/event-stream，传 */* 才能正常进入视图返回 SSE 流
            headers.setAccept(Collections.singletonList(MediaType.ALL));
        } else {
            headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        }
        return headers;
    }

    private byte[] buildChatPayloadBytes(String message, boolean reChat, boolean stream) {
        Map<String, Object> body = new HashMap<>(4);
        body.put("message", Collections.singletonMap("content", message));
        body.put("re_chat", reChat);
        body.put("stream", stream);
        try {
            return objectMapper.writeValueAsBytes(body);
        } catch (IOException e) {
            throw new MaxKbException("序列化 MaxKB 请求体失败", false, e);
        }
    }

    private String buildOpenUrl() {
        String base = StrUtil.removeSuffix(StrUtil.blankToDefault(properties.getBaseUrl(), "").trim(), "/");
        String path = StrUtil.blankToDefault(properties.getOpenPath(), "")
                .replace("{applicationId}", properties.getApplicationId());
        return base + path;
    }

    private String buildChatUrl(String chatId) {
        String base = StrUtil.removeSuffix(StrUtil.blankToDefault(properties.getBaseUrl(), "").trim(), "/");
        String path = StrUtil.blankToDefault(properties.getChatPath(), "")
                .replace("{applicationId}", properties.getApplicationId())
                .replace("{chatId}", chatId);
        return base + path;
    }

    private JsonNode parseJsonBody(byte[] body) {
        if (body == null || body.length == 0) {
            throw new MaxKbException("MaxKB 返回空响应体", false);
        }
        return parseJsonText(new String(body, StandardCharsets.UTF_8));
    }

    private JsonNode parseJsonText(String text) {
        try {
            return objectMapper.readTree(text);
        } catch (IOException e) {
            throw new MaxKbException("解析 MaxKB JSON 响应失败: " + StrUtil.maxLength(text, 200), false, e);
        }
    }

    private String readAllText(ClientHttpResponse response) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.getBody(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }

    private void validateSuccessCode(JsonNode root, int httpStatus) {
        if (root == null) {
            throw new MaxKbException("MaxKB 响应解析为空", false);
        }
        int code = root.path("code").asInt(200);
        if (code != 200) {
            String msg = root.path("message").asText("MaxKB 业务调用失败");
            throw new MaxKbException("MaxKB 业务错误(code=" + code + "): " + msg, isSessionInvalidError(httpStatus, msg));
        }
    }

    private MaxKbException translateHttpException(String action, HttpStatusCodeException e) {
        int status = e.getRawStatusCode();
        String bodyText = new String(e.getResponseBodyAsByteArray(), StandardCharsets.UTF_8);
        String detail = bodyText;
        try {
            JsonNode node = objectMapper.readTree(bodyText);
            if (node != null && node.has("message")) {
                detail = node.path("message").asText(bodyText);
            }
        } catch (Exception ignored) {
            // 响应体非 JSON 时保留原文本
        }
        boolean sessionInvalid = isSessionInvalidError(status, detail);
        log.warn("MaxKB {} 返回 HTTP {}: {}", action, status, StrUtil.maxLength(detail, 300));
        return new MaxKbException("MaxKB " + action + " HTTP " + status + ": " + detail, sessionInvalid, e);
    }

    private boolean isSessionInvalidError(int httpStatus, String message) {
        if (httpStatus == 404) {
            return true;
        }
        if (StrUtil.isBlank(message)) {
            return false;
        }
        String lower = message.toLowerCase();
        return lower.contains("conversation does not exist")
                || lower.contains("chat does not exist")
                || message.contains("会话不存在")
                || message.contains("对话不存在");
    }

    /**
     * MaxKB 调用异常封装，用于区分会话失效（可自动重建重试）与服务不可用（直接降级）
     */
    public static class MaxKbException extends RuntimeException {
        private final boolean sessionInvalid;

        public MaxKbException(String message, boolean sessionInvalid) {
            super(message);
            this.sessionInvalid = sessionInvalid;
        }

        public MaxKbException(String message, boolean sessionInvalid, Throwable cause) {
            super(message, cause);
            this.sessionInvalid = sessionInvalid;
        }

        public boolean isSessionInvalid() {
            return sessionInvalid;
        }
    }
}
