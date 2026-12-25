# AI 探店助手前端对接文档（MaxKB 后端接口）

> 适用前端仓库：`D:\develop\nginx-1.18.0\html\hmdp`（Vue 2 + Axios + Element UI，移动端 H5）
> 对应后端仓库：`D:\develop\hm-dianping`（Spring Boot `8081`，由 Nginx `8080` 通过 `/api` 反向代理）
> 关联后端方案：[MaxKB接入技术方案.md](MaxKB接入技术方案.md)

---

## 1. 本次后端变更总览

后端已通过 **BFF 代理模式** 接入本地 MaxKB（v3.0.0）RAG 知识库（收录黑马点评商户档案、探店笔记与平台规则），共新增 **3 个用户端接口**，全部复用既有登录 Token 鉴权体系与 Redis 会话/限流能力：

| 能力 | 方法与后端路径 | 前端经 Nginx 路径 | 推荐定位 | 是否需登录 |
|---|---|---|---|---|
| SSE 流式问答 | `POST /ai/chat/stream` | `POST /api/ai/chat/stream` | **主推**（实时打字机输出，避免长等待白屏） | 是（未登录 401） |
| 同步问答 | `POST /ai/chat` | `POST /api/ai/chat` | 兜底 / 快速联调（一次性返回完整回答） | 是（未登录 401） |
| 重置对话会话 | `DELETE /ai/chat/session` | `DELETE /api/ai/chat/session` | 开启新对话时清空后端托管的上下文 | 是（未登录 401） |

---

## 2. 前端对接必读避坑指南

对接前请务必核对以下 6 条约束（均来自当前前端 `js/common.js` 与后端真实行为）：

1. **`axios` vs 原生 `fetch` 的路径与拦截器差异（高优先级）**：
   - `POST /ai/chat`、`DELETE /ai/chat/session` 走现有 `axios`：`js/common.js` 已配置 `axios.defaults.baseURL = "/api"`，因此请求路径写 `"/ai/chat"`、`"/ai/chat/session"`，**不要**再拼 `/api`；Token 注入、401 跳登录和 `Result` 解包均由拦截器自动完成。
   - `POST /ai/chat/stream` 是 `POST` 请求的 SSE 流，**不能用 `EventSource`（仅支持 GET 且无法自定义 `authorization` 头），也不建议用 `axios`**，须使用浏览器原生 `fetch` + `ReadableStream` 读取。由于 `fetch` 不经过 `common.js` 拦截器，前端必须自行做到：
     - URL 写完整代理路径：`util.commonURL + "/ai/chat/stream"`（即 `"/api/ai/chat/stream"`）；
     - 手动在请求头带上 `authorization: sessionStorage.getItem("token")`；
     - 手动检查 `resp.status === 401`，未登录时提示 `"请先登录"` 并跳转 `"/login.html"`。
2. **必须覆写 `common.js` 的 2 秒全局超时**：
   - `js/common.js` 第 5 行写死了 `axios.defaults.timeout = 2000`（2 秒）。
   - 后端底层对接本地 Ollama 大模型（当前为 `qwen3:8b`），热启动响应约 **5~10 秒**，首次冷启动加载模型可能达 **30~60 秒**（后端读超时为 `90s`）。
   - 调用同步接口 `POST /ai/chat` 时**必须在单次请求中显式覆盖长超时**（建议 `{ timeout: 100000 }`），否则 2 秒必报 `"服务器异常"`。
3. **响应解包与 `non_null` 序列化**：
   - 后端配置了 Jackson `default-property-inclusion: non_null`，值为 `null` 的字段不会出现在 JSON 中（如 `DELETE /ai/chat/session` 成功仅返回 `{"success": true}`，没有 `data` 字段）。
   - 走 `axios` 时，`common.js` 响应拦截器已自动解包：`success === true` 时 `.then(({ data }) => ...)` 直接拿业务数据；`success === false` 时会直接 `Promise.reject(response.data.errorMsg)`，`.catch(err => ...)` 拿到的 `err` 就是中文错误字符串。
4. **会话由后端全托管，前端无需维护 `chatId`**：
   - 后端以当前登录用户 ID 为维度在 Redis 自动保存 `chat_id`（默认滑动 TTL **30 分钟**，每次成功对话自动续期，失效时自动重建并重试）。
   - 连续调用问答接口即自动携带多轮上下文；用户点击「开启新对话」时调用 `DELETE /ai/chat/session`，下一次提问会自动开启全新上下文。响应里的 `chatId` 前端仅作展示/排障即可，无需在请求体回传。
5. **限流与防连点**：
   - 单用户每分钟最多提问 **10 次**（同步接口与流式接口共享配额；空问题或超 1000 字的入参错误不消耗配额）。
   - 前端在请求进行中应禁用重复提交；流式输出期间支持用 `AbortController` 主动中断。
6. **Markdown 正文与安全渲染**：
   - 大模型返回的正文包含常见 Markdown 格式（如 `**粗体**`、编号列表、`\n` 换行），后端已自动剥离 `<think>` 思考标签与 MaxKB 节点进度事件。
   - 若直接纯文本展示，建议给气泡容器加 `white-space: pre-wrap`；若做 Markdown 渲染，务必先转义 HTML 特殊字符防 XSS，不要将原始字符串直接丢进 `v-html`。

---

## 3. 接口详细契约

### 3.1 SSE 流式问答（主推）

- **请求**：`POST /api/ai/chat/stream`（后端路径 `POST /ai/chat/stream`）
- **请求头**：
  ```http
  authorization: <用户登录 token>
  Content-Type: application/json; charset=utf-8
  ```
- **请求体（JSON）**：

| 字段 | 类型 | 必填 | 默认值 | 说明 |
|---|---|---|---|---|
| `message` | `String` | 是 | - | 用户提问内容；去首尾空白后不可为空，最大长度 **1000 字符** |
| `reChat` | `Boolean` | 否 | `false` | 是否要求模型重新生成回答，一般传 `false` 或省略 |

- **请求示例**：
  ```json
  {
    "message": "运河上街人均100以内有哪些推荐餐厅？",
    "reChat": false
  }
  ```

- **HTTP 状态与响应类型**：
  - 未登录 / token 失效：`HTTP 401`（无响应体）
  - 已登录（无论成功还是业务校验/限流/降级错误）：`HTTP 200`，`Content-Type: text/event-stream;charset=UTF-8`

- **SSE 事件规范（共 3 种事件）**：
  每条事件由 `event:<事件名>` 与 `data:<JSON>` 两行组成，事件之间以空行 `\n\n` 分隔。

  1. **增量正文事件 `event:message`**（触发多次，前端将每次的 `content` 追加到当前回答文本末尾）：
     ```text
     event:message
     data:{"chatId":"<example-chat-id>","isEnd":false,"content":"根据秒杀抢购规则"}

     event:message
     data:{"chatId":"<example-chat-id>","isEnd":false,"content":"，**同一张秒杀优惠券**"}
     ```
  2. **正常结束事件 `event:done`**（流结束标志，前端可关闭 loading 状态）：
     ```text
     event:done
     data:{"chatId":"<example-chat-id>","isEnd":true}
     ```
  3. **异常 / 校验 / 限流 / 降级事件 `event:error`**（发生错误时后端推送该事件并随即关闭连接，**不会**返回 HTTP 500 或普通 JSON 错误体）：
     ```text
     event:error
     data:{"errorMsg":"提问过于频繁，请稍后再试"}
     ```

- **SSE 事件 `data` 字段说明**：

| 事件名 | 字段 | 类型 | 说明 |
|---|---|---|---|
| `message` | `chatId` | `String` | 当前会话 ID |
| `message` | `content` | `String` | 本次推送的增量正文片段（直接拼接，非全量覆盖） |
| `message` | `isEnd` | `Boolean` | 固定为 `false` |
| `done` | `chatId` | `String` | 当前会话 ID |
| `done` | `isEnd` | `Boolean` | 固定为 `true` |
| `error` | `errorMsg` | `String` | 可直接提示给用户的中文错误原因 |

---

### 3.2 同步问答（兜底 / 快速联调）

- **请求**：`POST /api/ai/chat`（通过 `axios` 调用时写 `"/ai/chat"`，且必须显式设置 `{ timeout: 100000 }`）
- **请求头**：`authorization: <token>`、`Content-Type: application/json; charset=utf-8`
- **请求体**：与 3.1 完全一致：
  ```json
  {
    "message": "运河上街人均100以内有哪些推荐餐厅？",
    "reChat": false
  }
  ```
- **成功响应（HTTP 200）**：
  ```json
  {
    "success": true,
    "data": {
      "chatId": "<example-chat-id>",
      "answer": "在运河上街商圈，人均消费100元以内的推荐餐厅如下：\n\n1. **新白鹿餐厅(运河上街店)**\n   - 人均：61元\n   - 评分：4.7分\n   - 营业时间：10:30-21:00\n\n2. **浅草屋寿司（运河上街店）**\n   - 人均：88元\n   - 评分：4.6分\n   - 营业时间：11:00-21:30"
    }
  }
  ```
- **返回 `data` 字段说明**：

| 字段 | 类型 | 说明 |
|---|---|---|
| `chatId` | `String` | 本次使用的 MaxKB 会话 ID（同一用户 30 分钟内多轮问答自动复用） |
| `answer` | `String` | 大模型生成的完整回答正文 |

- **失败响应（HTTP 200，未登录为 HTTP 401）**：
  ```json
  {
    "success": false,
    "errorMsg": "AI 助手暂不可用，请稍后再试"
  }
  ```

---

### 3.3 重置对话会话

- **请求**：`DELETE /api/ai/chat/session`（通过 `axios` 调用时写 `"/ai/chat/session"`）
- **请求头**：`authorization: <token>`（无请求体）
- **行为说明**：删除当前登录用户在 Redis 中缓存的 `chat_id`；具有幂等性，当前无缓存会话时同样返回成功。重置后下一次提问会自动分配全新 `chatId`，不再关联之前的上下文。
- **成功响应（HTTP 200）**：
  ```json
  {
    "success": true
  }
  ```

---

### 3.4 全部业务错误文案汇总

下表列出后端所有可能返回的精确 `errorMsg`（流式接口通过 `event:error` 的 `data.errorMsg` 下发；同步接口通过 `Result.errorMsg` 下发）：

| 场景 | 触发接口 | 精确 `errorMsg` | 前端建议处理 |
|---|---|---|---|
| 未登录 / token 过期 | 全部 3 个接口 | HTTP `401`（无响应体） | 提示 `"请先登录"` 并跳 `/login.html` |
| 提问为空或全空白 | `/ai/chat`、`/ai/chat/stream` | `"问题内容不能为空"` | 轻提示，前端发送前建议也先 `trim()` 拦截 |
| 提问超过 1000 字 | `/ai/chat`、`/ai/chat/stream` | `"问题内容不能超过1000字"` | 轻提示，输入框可加 `maxlength="1000"` |
| 单用户 1 分钟超 10 次 | `/ai/chat`、`/ai/chat/stream` | `"提问过于频繁，请稍后再试"` | Toast 提示用户稍候再问 |
| 流式并发队列已满 | 仅 `/ai/chat/stream` | `"AI 助手当前请求较多，请稍后再试"` | Toast 提示稍后重试 |
| MaxKB 未启动 / 超时 / 未配置 Key | `/ai/chat`、`/ai/chat/stream` | `"AI 助手暂不可用，请稍后再试"` | 在对话区或 Toast 友好提示，不影响其他功能 |

---

## 4. 前端可直接复用的 JS 调用范例

以下示例完全兼容当前前端仓库（无 Webpack/TS 构建，原生 ES6 + 全局 `axios` / `util`），可直接放入页面 `<script>` 或抽成独立 `js/ai-chat.js` 使用。

### 4.1 主推：SSE 流式调用封装（`fetch` + `ReadableStream`）

已处理好 **TCP 分包断行拼接、多字节 UTF-8 跨块解码、401 跳登录、三种事件解析与主动取消**：

```javascript
/**
 * 调用后端 SSE 流式问答接口
 * @param {string} message 用户提问内容
 * @param {object} options 回调与控制项
 * @param {function({chatId: string, content: string, isEnd: boolean})} options.onMessage 收到增量正文回调
 * @param {function({chatId: string, isEnd: boolean})} [options.onDone] 流正常结束回调
 * @param {function(string)} [options.onError] 业务错误或网络异常回调（参数为可直接展示的中文文案）
 * @param {boolean} [options.reChat=false] 是否重新生成
 * @param {AbortSignal} [options.signal] 可选，用于用户点击「停止生成」中断请求
 */
async function streamAiChat(message, { onMessage, onDone, onError, reChat = false, signal } = {}) {
  const token = sessionStorage.getItem("token");
  const headers = { "Content-Type": "application/json; charset=utf-8" };
  if (token) {
    headers["authorization"] = token;
  }

  let resp;
  try {
    resp = await fetch(util.commonURL + "/ai/chat/stream", {
      method: "POST",
      headers,
      body: JSON.stringify({ message, reChat }),
      signal
    });
  } catch (err) {
    // 用户主动 Abort 取消时不弹错误
    if (err && err.name === "AbortError") {
      if (onDone) onDone({ chatId: "", isEnd: true, aborted: true });
      return;
    }
    if (onError) onError("网络连接异常，请稍后再试");
    return;
  }

  // fetch 不走 common.js 响应拦截器，须手动处理 401
  if (resp.status === 401) {
    if (onError) onError("请先登录");
    setTimeout(() => { location.href = "/login.html"; }, 200);
    return;
  }
  if (!resp.ok || !resp.body) {
    if (onError) onError("AI 助手暂不可用，请稍后再试");
    return;
  }

  const reader = resp.body.getReader();
  const decoder = new TextDecoder("utf-8");
  let buffer = "";
  let completed = false;

  // 解析单个完整 SSE 事件块（空行分隔）
  const dispatchBlock = (block) => {
    let eventName = "message";
    const dataLines = [];
    for (const rawLine of block.split(/\r?\n/)) {
      if (rawLine.startsWith("event:")) {
        eventName = rawLine.slice(6).trim();
      } else if (rawLine.startsWith("data:")) {
        dataLines.push(rawLine.slice(5).trim());
      }
    }
    if (dataLines.length === 0) return;

    let payload;
    try {
      payload = JSON.parse(dataLines.join("\n"));
    } catch (e) {
      return;
    }

    if (eventName === "message") {
      if (onMessage) onMessage(payload);
    } else if (eventName === "done") {
      completed = true;
      if (onDone) onDone(payload);
    } else if (eventName === "error") {
      completed = true;
      if (onError) onError(payload.errorMsg || "AI 助手暂不可用，请稍后再试");
    }
  };

  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) {
        buffer += decoder.decode();
        break;
      }
      buffer += decoder.decode(value, { stream: true });

      // 按双换行拆分完整事件块，残留半包留在 buffer 等待下一块
      const blocks = buffer.split(/\r?\n\r?\n/);
      buffer = blocks.pop() || "";
      for (const block of blocks) {
        if (block.trim()) dispatchBlock(block);
      }
    }
    if (buffer.trim()) {
      dispatchBlock(buffer);
    }
    if (!completed && onDone) {
      onDone({ chatId: "", isEnd: true });
    }
  } catch (err) {
    if (err && err.name === "AbortError") {
      if (onDone) onDone({ chatId: "", isEnd: true, aborted: true });
      return;
    }
    if (!completed && onError) {
      onError("流式接收中断，请稍后再试");
    }
  }
}

// ===== 使用示例（Vue 2 methods 中） =====
// this.controller = new AbortController();
// const assistantMsg = { role: "assistant", content: "" };
// this.messages.push(assistantMsg);
// streamAiChat(this.inputText, {
//   signal: this.controller.signal,
//   onMessage: ({ content }) => { assistantMsg.content += content; },
//   onDone: () => { this.sending = false; },
//   onError: (msg) => { this.sending = false; this.$message.error(msg); }
// });
```

### 4.2 兜底：同步问答调用（复用 `axios` 并覆写长超时）

```javascript
/**
 * 同步调用 AI 问答（必须覆盖 common.js 默认的 2000ms 超时）
 */
function askAiSync(message, reChat = false) {
  return axios.post(
    "/ai/chat",
    { message, reChat },
    { timeout: 100000 } // 覆盖 2000ms 默认超时，与后端 90s 读超时留足余量
  );
}

// 使用示例：
// askAiSync("运河上街人均100以内有哪些推荐餐厅？")
//   .then(({ data }) => {
//     console.log("chatId:", data.chatId);
//     console.log("answer:", data.answer);
//   })
//   .catch(err => this.$message.error(err));
```

### 4.3 重置对话会话（开启新对话）

```javascript
/**
 * 清空后端托管的当前用户会话，下次提问重新分配 chatId
 */
function resetAiSession() {
  return axios.delete("/ai/chat/session");
}

// 使用示例：
// resetAiSession()
//   .then(() => {
//     this.messages = [];
//     this.$message.success("已开启新对话");
//   })
//   .catch(err => this.$message.error(err));
```

---

## 5. Nginx SSE 配置与本地联调自测指南

### 5.1 Nginx SSE 零缓冲配置（联调流式必看）

当前 `D:\develop\nginx-1.18.0\conf\nginx.conf` 中的通用 `location /api` 块默认开启响应缓冲（`proxy_buffering on`）且读取超时为默认的 `60s`。若直接通过 `http://localhost:8080/api/ai/chat/stream` 联调，会出现**文字攒到最后一次性吐出（无打字机效果）**或冷启动超 60 秒被 Nginx 截断（504）的现象。

联调流式接口时，请在 `D:\develop\nginx-1.18.0\conf\nginx.conf` 的 `server { ... }` 内新增以下精准匹配块（可放在 `location /api` 之前；同时若要让同步 `/api/ai/chat` 也能容忍 90s 推理，建议为同步块或 `/api` 适当调大 `proxy_read_timeout`）：

```nginx
        # AI SSE 流式问答：关闭代理缓冲并延长读超时，保证打字机效果实时透传
        location = /api/ai/chat/stream {
            proxy_http_version 1.1;
            proxy_set_header Connection "";
            proxy_pass_request_headers on;
            proxy_buffering off;
            proxy_cache off;
            chunked_transfer_encoding on;
            proxy_read_timeout 120s;
            proxy_send_timeout 120s;
            rewrite /api(/.*) $1 break;
            proxy_pass http://backend;
        }

        # AI 同步问答：延长读超时以匹配后端 90s 超时配置
        location = /api/ai/chat {
            default_type application/json;
            proxy_http_version 1.1;
            proxy_pass_request_headers on;
            proxy_read_timeout 120s;
            rewrite /api(/.*) $1 break;
            proxy_pass http://backend;
        }
```

> 说明：本次未自动修改本机 `nginx.conf`；修改保存后在 `D:\develop\nginx-1.18.0` 目录执行 `.\nginx.exe -s reload` 即可热加载生效。

### 5.2 本地联调环境与自测步骤

1. **前置服务端口**：
   - 前端静态与 `/api` 反代：`http://localhost:8080`（Nginx）
   - 后端 Spring Boot：`http://localhost:8081`
   - MaxKB 服务：`http://localhost:18080`（Docker 容器 `maxkb`，已解耦 8080 端口冲突）
2. **启动后端（通过环境变量注入 API Key，不要写进代码）**：
   ```powershell
   $env:MAXKB_API_KEY = "<你的 MaxKB 应用 API Key>"
   & "D:\jdk-17\jdk-17.0.19+10\bin\java.exe" "-Dfile.encoding=UTF-8" -jar "D:\develop\hm-dianping\target\hm-dianping-0.0.1-SNAPSHOT.jar"
   ```
3. **快速接口冒烟命令（确认走通后端再排查前端）**：
   ```powershell
   # 登录拿到 token 后替换 <token>（手机号可用库中已有测试号 13686869696）
   # 1) 测 SSE 流式（直连 8081；配好 Nginx 后也可改为 http://127.0.0.1:8080/api/ai/chat/stream）
   curl.exe -sS -N -X POST "http://127.0.0.1:8081/ai/chat/stream" `
     -H "authorization: <token>" -H "Content-Type: application/json; charset=utf-8" `
     -d '{"message":"运河上街人均100以内有哪些推荐餐厅？"}'

   # 2) 测同步问答
   curl.exe -sS -X POST "http://127.0.0.1:8081/ai/chat" `
     -H "authorization: <token>" -H "Content-Type: application/json; charset=utf-8" `
     -d '{"message":"第一家营业到几点？"}'

   # 3) 测重置会话
   curl.exe -sS -X DELETE "http://127.0.0.1:8081/ai/chat/session" -H "authorization: <token>"
   ```

### 5.3 前端联调必测验收清单
- **未登录保护**：清空 `sessionStorage` 中的 `token` 后调用流式/同步接口，确认触发 `401` 并正确跳转 `/login.html`。
- **流式打字机体验**：提问后确认文字逐字/逐词实时追加（而非卡住几秒后整段一次性出现），结束后 loading 状态正常关闭。
- **多轮追问与重置**：先问 *“运河上街人均100以内有哪些推荐餐厅？”*，接着追问 *“第一家营业到几点？”*，应结合上文正确回答新白鹿营业至 21:00；点击「新对话」调 `DELETE /ai/chat/session` 后，再次提问已分配新 `chatId`。
- **异常与降级体验**：分别测试空消息、超长消息、连续快速提问超 10 次、以及停掉 `maxkb` 容器时，前端均能从 `event:error`（或 `catch`）正确弹出中文提示并恢复可输入状态，不卡死在 loading。
