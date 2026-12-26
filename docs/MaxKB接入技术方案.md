# MaxKB 接入技术方案

> 状态：**Phase 0 与 Phase 1 均已完成实施并通过验收**。
>
> 选型说明：采用 **方案 B（Spring Boot BFF 代理 + MaxKB 静态 RAG 知识库）**，仅覆盖 **Phase 0（本地环境与知识库就绪）** 与 **Phase 1（Java 后端最小闭环）**，暂不改动前端与 Nginx，全部通过后端接口联调验证。

---

## 1. 范围与边界

- **本方案包含**：
  1. **Phase 0（环境与知识库准备）**：解决本地 `8080` 端口冲突、确认 MaxKB 容器与宿主机 Ollama 连通、准备黑马点评静态知识库文档（商户、探店笔记、平台规则）、在 MaxKB 创建 RAG 应用并获取 API Key 及核对精确端点。
  2. **Phase 1（后端最小闭环）**：在现有 `hm-dianping` 工程内封装 MaxKB 对话客户端，提供同步问答、SSE 流式问答、会话重置 3 个用户端接口，集成现有登录鉴权、Redis 会话管理、Redis 单用户限流与弱依赖降级。
- **本方案不含**：
  - 前端页面开发与 `nginx.conf` 改造（本次仅做后端，使用 PowerShell `Invoke-RestMethod` 与 `curl.exe` 验收）
  - 数据库表结构变更（不修改 `src/main/resources/db/hmdp.sql`，不执行任何 DDL）
  - 新增第三方 Maven 依赖或升级 Java / Spring Boot 版本
  - 知识库变更异步同步、MaxKB 回调业务接口等扩展能力（本次不做）

---

## 2. 总体架构与核心约束

```mermaid
flowchart LR
    C["调用方 (PowerShell / 后续前端)"] -->|"authorization: token"| I["RefreshTokenInterceptor (0) -> LoginInterceptor (1)"]
    I --> CTL["AiChatController (/ai/**)"]
    CTL --> SVC["AiChatServiceImpl"]
    SVC -->|"1. 单用户限流 / 读写 chat_id"| R["Redis (<REDIS_HOST>:6379)"]
    SVC -->|"2. 携带后端 API Key 转发"| CLI["MaxKbClient (RestTemplate)"]
    CLI -->|"HTTP / SSE (127.0.0.1:18080)"| MK["MaxKB Docker 容器 (RAG + pgvector)"]
    MK -->|"host.docker.internal:11434"| OL["宿主机 Ollama (qwen2.5:3b)"]
```

### 核心设计约束

1. **零新增依赖**：复用工程已有组件（Spring Boot 2.3.12 内置 `RestTemplate` / `SseEmitter`、`StringRedisTemplate`、`Jackson`、`Hutool`、`Lombok`），不动 `pom.xml`。
2. **复用现有认证体系**：`/ai/**` **不加入** `MvcConfig` 白名单，自动受 `RefreshTokenInterceptor`（`order=0`）+ `LoginInterceptor`（`order=1`）保护；未登录返回 HTTP 401 且无响应体，已登录通过 `UserHolder.getUser()` 获取当前用户 ID。
3. **API Key 服务端收敛**：MaxKB 应用的 `API Key` 仅保存在后端配置/环境变量中，不向客户端暴露。
4. **弱依赖与优雅降级（关键）**：
   - `MaxKbClient` 在 Spring 启动期**不做任何网络建连检查**；
   - 即使本机未启动 Docker Desktop 或 `maxkb` 容器已停止，`hm-dianping` 仍可正常启动，原有商户、秒杀、笔记等所有链路不受任何影响；
   - 仅当请求 `/ai/**` 时，若 MaxKB 不可达、超时或未启用，捕获异常并降级返回友好提示，不向外抛裸异常。
5. **与现有响应规范对齐**：普通 JSON 接口统一返回 `Result{success, errorMsg, data, total}`；SSE 流式接口在建立流前完成参数校验与限流校验，建流后通过独立事件推送内容或错误信息，避免触发 `WebExceptionAdvice` 对 `text/event-stream` 响应二次写出 JSON。

---

## 3. Phase 0：本地环境与 MaxKB 应用准备

### 3.1 解除 `8080` 端口冲突

现有 `D:\develop\nginx-1.18.0\conf\nginx.conf` 监听 `8080`，而此前部署 MaxKB 映射的宿主机端口也为 `8080`。由于 MaxKB 数据已持久化在宿主机 `D:\maxkb`，重建容器改用 `18080` 端口即可保留全部历史数据：

```powershell
# 启动 Docker Desktop 就绪后执行
docker rm -f maxkb
docker run -d --name=maxkb --restart=always -p 18080:8080 -v D:/maxkb:/opt/maxkb registry.fit2cloud.com/maxkb/maxkb

# 验证容器运行与 Web 可访问
docker ps --filter name=maxkb
Invoke-WebRequest -Uri http://localhost:18080 -UseBasicParsing -TimeoutSec 10
```

端口约定：
- 黑马点评前端 Nginx：`http://localhost:8080`
- 黑马点评后端 Spring Boot：`http://localhost:8081`
- MaxKB 管理与 API 服务：`http://localhost:18080`
- 宿主机 Ollama：`http://host.docker.internal:11434`（容器视角）

### 3.2 验证 Ollama 与 MaxKB 模型配置

1. 确认宿主机 Ollama 正常运行且环境变量 `OLLAMA_HOST=0.0.0.0` 已生效（如必要在容器内执行 `docker exec maxkb curl -s http://host.docker.internal:11434/api/tags` 确认可见 `qwen2.5:3b`）。
2. 登录 `http://localhost:18080`（使用本地 MaxKB 管理员账号登录），在模型设置中确认：
   - **大语言模型**：宿主机 Ollama（`http://host.docker.internal:11434`），当前已配置并实测通过的模型为 `qwen3:8b`（GPU 加速，热启动约 5~10 秒；本地 Ollama 也保留了 `qwen2.5:3b` 可按需在 MaxKB 后台切换）；
   - **向量模型（Embedding）**：MaxKB 内置中文向量模型 `maxkb-embedding`（`shibing624_text2vec-base-chinese`）。

### 3.3 知识库文档准备与导入

基于当前 `src/main/resources/db/hmdp.sql` 的业务数据，准备 2 份结构化静态 Markdown 文档上传至 MaxKB 知识库（建议知识库命名：`黑马点评知识库`）：

1. **`商户与探店笔记知识库.md`**：
   - 将现有 `tb_shop`（14 家商户的名称、分类、商圈、地址、人均消费、评分、营业时间）按“每家店一个清晰标题分段”整理；
   - 将现有 `tb_blog`（探店笔记标题、关联店铺、菜品推荐、环境与个人感受，清洗掉 `<br/>` 等 HTML 标签）按“每篇笔记一个分段”整理。
   - （实施阶段可直接从本地库导出生成该文件，不提交到代码核心逻辑，也可归档到文档或临时导入目录。）
2. **`平台使用与规则说明.md`**：
   - 整理黑马点评常见客服问答：登录与验证码有效期（2 分钟）、优惠券与秒杀券规则（生效时间、库存限制、一人一单）、探店笔记发布与点赞、关注推送、每日签到与连续签到统计规则。

导入后在 MaxKB 中检查分段结果与向量化状态（确认状态全部为「成功」），并用内置「命中测试」验证如 *“运河上街人均 100 以内有哪些餐厅”*、*“秒杀券一个人能买几张”* 能稳定召回对应分段。

### 3.4 创建应用、获取 API Key 并核对精确端点

1. 在 MaxKB 新建应用（如 `黑马点评探店助手`），绑定上述知识库与 `qwen2.5:3b` 模型；
2. 配置系统提示词（Prompt）约束：仅基于检索到的黑马点评商户、探店笔记与规则作答，未命中知识库时明确告知暂未收录，避免胡编店铺地址或价格；
3. 在应用的 **API Key 管理** 中开启 API Key（`enable_api_key = true`）并发布应用，创建应用 `API Key`（前缀 `agent-...`）；
4. **实测确认的当前镜像（MaxKB v3.0.0）精确 Chat API 契约**：
   - **认证请求头**：`Authorization: Bearer <API Key>`；
   - **打开会话**：`GET /chat/api/v3/application/{applicationId}/open` → 返回 `{"code":200,"data":"<chat_id>"}`；
   - **发送消息**：`POST /chat/api/v3/application/{applicationId}/chat/{chatId}/chat_message`；
   - **请求体**（注意 v3 的 `message` 为对象）：`{"message":{"content":"用户问题"},"re_chat":false,"stream":false|true}`；
   - **同步响应（`stream=false`）**：`{"code":200,"data":{"chat_id":"...","content":"正式回答","is_end":true,...}}`（应用开启 `reasoning_content_enable=true` 后 `<think>` 已由 MaxKB 剥离，仅返回正文）；
   - **流式响应（`stream=true`）**：SSE 行以 `data: ` 开头、以 `data: [DONE]` 结束；每个 JSON 的 `content` 为事件数组，仅提取 `type == "TEXT"` 条目的 `content` 字段作为正文增量，忽略 `type == "PROGRESS"` 等节点状态事件。

---

## 4. Phase 1：后端接口与核心实现设计

### 4.1 配置项设计

在 `src/main/resources/application.yaml` 的 `hmdp:` 下新增 `ai.maxkb` 配置节点：

```yaml
hmdp:
  mq:
    type: stream
  ai:
    maxkb:
      enabled: true
      base-url: ${MAXKB_BASE_URL:http://127.0.0.1:18080}
      application-id: ${MAXKB_APPLICATION_ID:}
      api-key: ${MAXKB_API_KEY:}
      auth-prefix: "Bearer "
      open-path: /chat/api/v3/application/{applicationId}/open
      chat-path: /chat/api/v3/application/{applicationId}/chat/{chatId}/chat_message
      connect-timeout-ms: 5000
      read-timeout-ms: 90000
      rate-limit-per-minute: 10
      session-ttl-minutes: 30
```

配套配置类 `config/MaxKbProperties.java`（`@ConfigurationProperties(prefix = "hmdp.ai.maxkb")`）：
- `application-id` 与 `api-key` 均默认通过环境变量（`${MAXKB_APPLICATION_ID:}` / `${MAXKB_API_KEY:}`）或本机 `.gitignore` 忽略的 `config/application.yaml` 注入，本地启动前在 PowerShell 设置 `$env:MAXKB_API_KEY = "application-xxx"`，避免把真实密钥或应用 ID 硬编码提交进仓库；
- `read-timeout-ms` 默认 `90000`（90 秒），兼容本地 `qwen3:8b` 首次冷启动加载模型与推理耗时（热启动约 5~10 秒）；
- `enabled: false` 或 `api-key` 为空时，接口直接走降级提示。

### 4.2 Redis 键与规则设计

在 `utils/RedisConstants.java` 中追加常量（不写裸字符串，TTL 显式使用 `TimeUnit`）：

| 常量名 | Key 前缀 | 默认 TTL | 用途与结构 |
|---|---|---|---|
| `AI_CHAT_SESSION_KEY` | `ai:chat:session:` | `30L`（`TimeUnit.MINUTES`） | String：`ai:chat:session:{userId}` → MaxKB 的 `chat_id`，每次成功对话后滑动续期 |
| `AI_RATE_LIMIT_KEY` | `ai:rate:limit:` | `60L`（`TimeUnit.SECONDS`） | String 计数器：`ai:rate:limit:{userId}`，单用户每分钟固定窗口限流 |

限流逻辑（单用户防刷，保护本机 Ollama 算力）：
- 每次调用 `/ai/chat` 或 `/ai/chat/stream` 前，先对 `ai:rate:limit:{userId}` 执行 `increment(key)`；
- 当返回值为 `1`（或兜底检测 `getExpire(key) == -1`）时显式设置过期时间 `60s`；
- 当计数超过 `rate-limit-per-minute`（默认 10 次/分钟）时，直接拒绝请求并返回 `Result.fail("提问过于频繁，请稍后再试")`。

### 4.3 接口清单与契约

Controller 路径前缀：`/ai`，全部需登录态（走现有 `LoginInterceptor`）。

| 接口 | 方法 | 请求体 / 参数 | 返回结构 | 说明 |
|---|---|---|---|---|
| 同步问答 | `POST /ai/chat` | `{"message":"运河上街人均100以内吃什么","reChat":false}` | `Result.ok(AiChatResponse{chatId, answer})` | 同步等待 MaxKB 完整回答，适合一期 PowerShell 联调与验收 |
| 流式问答 | `POST /ai/chat/stream` | `{"message":"运河上街人均100以内吃什么","reChat":false}` | `text/event-stream`（SSE） | 使用 `SseEmitter` 实时转发 MaxKB 分片事件，支持打字机输出 |
| 重置会话 | `DELETE /ai/chat/session` | 无 | `Result.ok()` | 删除当前用户的 `ai:chat:session:{userId}`，下次提问重新创建 `chat_id` |

#### 请求与响应 DTO

- `dto/AiChatRequest.java`：
  - `message`（`String`）：必填，去除首尾空白后不能为空，长度限制 `<= 1000` 字符（超长返回 `Result.fail("问题内容不能超过1000字")`）；
  - `reChat`（`Boolean`）：可选，默认 `false`，透传给 MaxKB 控制是否重新生成。
- `dto/AiChatResponse.java`：
  - `chatId`（`String`）：本次使用的 MaxKB 会话 ID；
  - `answer`（`String`）：大模型生成的完整回答文本。

#### SSE 流式问答（`POST /ai/chat/stream`）关键实现细节

1. **前置同步校验**：在创建 `SseEmitter` 之前，先在主请求线程完成 `UserHolder.getUser()` 获取 `userId`、入参校验、服务开关/API Key 检查、Redis 限流检查；若校验不通过，直接返回对应的错误事件或前置拦截，避免占用异步线程。
2. **ThreadLocal 安全传递**：异步流式读取线程**不会继承**主线程的 `UserHolder`，必须在提交给线程池之前把 `userId` 等值提取为局部变量传入。
3. **专用有界线程池**：在 `AiChatServiceImpl`（或独立配置类）维护小型有界线程池（如核心线程 4、最大线程 8、队列容量 32、自定义线程名前缀 `ai-sse-`），防止并发请求打满 Tomcat 工作线程或导致本地 Ollama 堆积；线程池满时拒绝并返回友好提示。
4. **SSE 事件格式**：
   - 内容分片：`event: message` + `data: {"chatId":"...","content":"增量文本","isEnd":false}`
   - 正常结束：`event: done` + `data: {"chatId":"...","isEnd":true}`，随后调用 `emitter.complete()`
   - 异常降级：`event: error` + `data: {"errorMsg":"AI 助手暂不可用，请稍后再试"}`，随后调用 `emitter.complete()`（**不要**调用 `emitter.completeWithError(e)` 将异常抛给 `WebExceptionAdvice`，否则 Spring 会尝试用 JSON 序列化 `Result` 写入 `text/event-stream` 响应导致二次异常）。
5. **超时设置**：`new SseEmitter(readTimeoutMs + 10_000L)`，注册 `onTimeout` / `onCompletion` / `onError` 回调确保资源释放。

### 4.4 `MaxKbClient` 封装与容错设计

新建 `utils/MaxKbClient.java`（`@Component`）：

1. **独立 `RestTemplate` 实例**：
   - 在 `MaxKbClient` 内部或配置类单独构造专用 `RestTemplate`（配置 `SimpleClientHttpRequestFactory`，显式设置 `connectTimeout` 与 `readTimeout`），避免全局 Bean 冲突；
   - 构造过程**不发起任何 HTTP 请求**，保证弱依赖。
2. **核心方法**：
   - `String openChatSession()`：调用 `open-path`，解析返回 JSON 中的 `data`（即 `chat_id`）；
   - `String chatSync(String chatId, String message, boolean reChat)`：调用 `chat-path`（请求体 `{"message":{"content":message},"re_chat":reChat,"stream":false}`），解析返回 JSON 中的 `data.content`；
   - `void chatStream(String chatId, String message, boolean reChat, Consumer<String> onDelta)`：使用 `RestTemplate#execute` 的 `ResponseExtractor`，逐行读取响应 `InputStream`（UTF-8），解析 `data:` 前缀行；遇到 `data: [DONE]` 正常结束，其余行解析 JSON 数组 `content[]`，提取 `type == "TEXT"` 元素的 `content` 字段回调 `onDelta`（跳过 `PROGRESS` 等非正文事件）。
3. **会话过期自动重试（自愈）**：
   - `AiChatServiceImpl` 优先从 Redis 读取 `ai:chat:session:{userId}`；
   - 若缓存不存在，则调用 `openChatSession()` 生成并写入 Redis（TTL 30 分钟）；
   - 若携带已有 `chat_id` 调用 MaxKB 时对方返回“会话不存在 / 无效 chat_id”（HTTP 404 或业务码指示会话失效），自动删除 Redis 中失效的 `chat_id`，重新 `openChatSession()` 写入 Redis 并**自动重试 1 次**，对调用方无感；
   - 每次对话成功后刷新 Redis 会话 TTL。
4. **统一异常封装**：
   - 新建轻量非受检异常（或内部异常类型）区分“会话失效（可重试）”与“服务不可用/超时/鉴权失败（直接降级）”；
   - `AiChatServiceImpl` 捕获所有连接异常、超时异常、HTTP 异常，打 `warn/error` 日志，对外返回统一友好提示（例如 `Result.fail("AI 助手暂不可用，请稍后再试")`）。

---

## 5. 改动与新增文件清单

### 修改既有文件（2 个）
- `src/main/resources/application.yaml`
  - 新增 `hmdp.ai.maxkb.*` 配置节点（端口 `18080`、API Key 环境变量占位、路径、超时、限流与会话 TTL）。
- `src/main/java/com/hmdp/utils/RedisConstants.java`
  - 新增 `AI_CHAT_SESSION_KEY`、`AI_CHAT_SESSION_TTL`、`AI_RATE_LIMIT_KEY`、`AI_RATE_LIMIT_TTL` 常量。

### 新增文件（7 个）
- `src/main/java/com/hmdp/config/MaxKbProperties.java`：绑定 `hmdp.ai.maxkb.*` 配置属性。
- `src/main/java/com/hmdp/dto/AiChatRequest.java`：问答请求入参 DTO。
- `src/main/java/com/hmdp/dto/AiChatResponse.java`：同步问答出参 DTO。
- `src/main/java/com/hmdp/utils/MaxKbClient.java`：封装 MaxKB 打开会话、同步问答、SSE 流式读取与异常分类。
- `src/main/java/com/hmdp/service/IAiChatService.java`：AI 对话服务接口。
- `src/main/java/com/hmdp/service/impl/AiChatServiceImpl.java`：实现限流、Redis 会话管理、失效自愈重试、SSE 异步转发与优雅降级。
- `src/main/java/com/hmdp/controller/AiChatController.java`：暴露 `POST /ai/chat`、`POST /ai/chat/stream`、`DELETE /ai/chat/session`。

> 说明：无需修改 `MvcConfig.java`、`pom.xml`、`WebExceptionAdvice.java` 及任何既有业务表或 Service。

---

## 6. 实施顺序与可复现验证步骤

### 实施顺序
1. **完成 Phase 0**：重建 `maxkb` 容器到 `18080` 端口 → 校验 Ollama 连通 → 导入 2 份黑马点评知识库文档并完成向量化 → 创建应用、生成 API Key、在 Swagger 中确认精确 API 路径与返回字段格式。
2. **完成 Phase 1 编码**：依次新增配置与常量 → 实现 `MaxKbClient` → 实现 `AiChatServiceImpl` → 实现 `AiChatController`。
3. **编译打包与启动**：
   ```powershell
   $env:JAVA_HOME = "D:\jdk-17\jdk-17.0.19+10"
   & "D:\IntelliJ IDEA 2026.1.3\plugins\maven\lib\maven3\bin\mvn.cmd" `
     -f "D:\develop\hm-dianping\pom.xml" "-Dlombok.version=1.18.48" "-DskipTests" package

   $env:MAXKB_API_KEY = "<你在 MaxKB 创建的应用 API Key>"
   java -jar D:\develop\hm-dianping\target\hm-dianping-0.0.1-SNAPSHOT.jar
   ```

### 验证用例（重点校验返回 JSON 中的 `success` 字段）

1. **未登录拦截校验**：不带 `authorization` 请求 `POST http://127.0.0.1:8081/ai/chat`，预期返回 **HTTP 401**。
2. **登录获取 Token**：先调用 `POST /user/code?phone=13686869696` 与 `POST /user/login` 拿到 `token`。
3. **入参校验**：发送空 `message` 或超过 1000 字符的 `message`，预期返回 `{"success":false,"errorMsg":"..."}`，且不消耗 MaxKB 调用。
4. **同步问答与知识库命中**：
   ```powershell
   $headers = @{ authorization = $token }
   $body = @{ message = "运河上街人均100以内有哪些推荐餐厅？" } | ConvertTo-Json -Compress
   Invoke-RestMethod -Uri "http://127.0.0.1:8081/ai/chat" -Method Post -Headers $headers `
     -ContentType "application/json; charset=utf-8" -Body ([System.Text.Encoding]::UTF8.GetBytes($body))
   ```
   预期返回 `success=true`，`data.chatId` 非空，`data.answer` 准确提及新白鹿餐厅/浅草屋寿司等知识库内商户；检查 Redis 存在 `ai:chat:session:{userId}` 且 TTL 约 30 分钟。
5. **多轮上下文复用与会话重置**：
   - 继续问 *“第一家营业到几点？”*，预期复用同一个 `chatId`；
   - 调用 `DELETE http://127.0.0.1:8081/ai/chat/session`，预期 `success=true` 且 Redis 键被删除；再次提问会分配新的 `chatId`。
6. **SSE 流式问答验证**：
   ```powershell
   curl.exe -N -X POST "http://127.0.0.1:8081/ai/chat/stream" `
     -H "authorization: $token" `
     -H "Content-Type: application/json" `
     -d '{"message":"秒杀优惠券一个人能抢几张？"}'
   ```
   预期终端逐段输出 `event:message` / `data:...`，结束后输出 `event:done` 并正常关闭连接。
7. **限流校验**：1 分钟内连续请求超过 10 次，第 11 次预期返回 `success=false`，提示「提问过于频繁，请稍后再试」。
8. **弱依赖与优雅降级校验**：
   - 执行 `docker stop maxkb`，确认 `hm-dianping` 重启仍能正常启动（端口 8081 就绪、`/shop/1` 正常返回）；
   - 此时调用 `POST /ai/chat`，预期返回 `{"success":false,"errorMsg":"AI 助手暂不可用，请稍后再试"}`，不报 500 堆栈给客户端；
   - 验证完毕执行 `docker start maxkb` 恢复。

---

## 7. 风险与注意事项

- **MaxKB v2 接口字段核对**：不同小版本的 MaxKB v2 在 `open` / `chat_message` 路径或 JSON 字段（如 `data`、`content`、`is_end`）上可能略有差异，实施 Phase 1 代码前务必先按 Phase 0 第 3.4 步对照本地实例自带的 Swagger 响应样例，确保 `MaxKbClient` 解析字段 100% 匹配。
- **本地模型耗时与并发**：`qwen2.5:3b` 在本机推理首次加载模型（冷启动）可能需要 10~30 秒，后续响应加快；已将 `read-timeout-ms` 默认设为 60 秒并配合每用户每分钟限流 + 有界线程池，避免并发把本机资源打满。
- **不触碰既有已知问题**：本次方案严格隔离在 `/ai/**` 与新增类内，不改动 `AGENTS.md` §9 记录的既有问题。
- **密钥安全**：不要将真实 `API Key` 直接明文提交到 git，统一通过启动环境变量 `MAXKB_API_KEY` 注入。
