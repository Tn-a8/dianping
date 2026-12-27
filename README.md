# 黑马点评（hm-dianping）后端服务

基于 **Spring Boot 2.3.12 + MyBatis-Plus + MySQL + Redis + Redisson + MaxKB RAG** 构建的本地生活与探店社区后端服务，覆盖商户多级缓存、高并发优惠券秒杀（Lua 原子脚本 + Redis Stream 异步削峰 + 唯一索引防重）、探店两级点评、Feed 滚动分页关注流、BitMap 签到以及 **BFF 代理模式的 AI 探店助手（SSE 流式问答）**。

> 对应前端仓库：[Tn-a8/dianping-app](https://github.com/Tn-a8/dianping-app)（Vue 2 + Element UI，Apple iOS HIG 移动端 H5，Nginx `8080` 通过 `/api` 代理至本服务 `8081`）

---

## 完整操作演示

> 完整串联：**发现页浏览商户** → **分类与评分排序** → **探店笔记与两级点评** → **查看优惠券与秒杀库存** → **秒杀下单（返回全局唯一订单 ID 并异步落库扣减库存）** → **一人一单防重拦截** → **AI 探店助手 RAG 流式问答**

<p align="center">
  <img src="./docs/readme/demo-flow.gif" alt="黑马点评全链路操作演示" width="320" />
</p>

---

## 核心功能实景展示

### 一、商户浏览与点评

<table>
  <tr>
    <td align="center" valign="top" width="33%">
      <img src="./docs/readme/01-discover-home.png" alt="发现首页" width="230" />
      <p align="left">
        <b>页面路径：</b><code>/index.html</code>（接口 <code>GET /shop-type/list</code>、<code>GET /blog/hot</code>）<br/>
        <b>用户操作：</b>打开首页加载 10 大商户分类与热门探店笔记流，滑动翻页并对笔记点赞。<br/>
        <b>技术点：</b>商户分类列表整表缓存于 Redis <code>cache:shop:type:</code>；笔记点赞采用 DB 计数 + Redis ZSet <code>blog:liked:{id}</code>（score 为时间戳），支持高并发防重与 Top 5 点赞用户有序查询。
      </p>
    </td>
    <td align="center" valign="top" width="33%">
      <img src="./docs/readme/02-shop-list-sort.png" alt="分类商户与评分排序" width="230" />
      <p align="left">
        <b>页面路径：</b><code>/shop-list.html?type=1&amp;name=美食</code>（接口 <code>GET /shop/of/type</code>）<br/>
        <b>用户操作：</b>按商户分类筛选店铺，切换「综合 / 人气 / 评分」排序并下拉加载下一页。<br/>
        <b>技术点：</b>通过 MyBatis-Plus 分页插件执行分类检索与排序字段安全白名单映射；进入商户详情时由通用 <code>CacheClient</code> 走空值缓存防穿透（并封装互斥锁与逻辑过期方案应对热点 Key 击穿），商户更新执行先更新库再删缓存。
      </p>
    </td>
    <td align="center" valign="top" width="33%">
      <img src="./docs/readme/03-blog-detail-comments.png" alt="探店笔记两级点评" width="230" />
      <p align="left">
        <b>页面路径：</b><code>/blog-detail.html?id=4</code>（接口 <code>/blog-comments/**</code>、<code>/blog/{id}</code>）<br/>
        <b>用户操作：</b>查看探店正文与关联商户，在底部发表一级评论与楼层内二级回复，支持作者编辑/删除本人笔记及删除本人评论。<br/>
        <b>技术点：</b><code>BlogCommentsServiceImpl</code> 强制两级评论模型（<code>parentId</code> / <code>answerId</code> 归属校验），删除一级评论同事务级联清理子回复并精准扣减 <code>tb_blog.comments</code>；修改笔记采用显式字段白名单更新，删除笔记同事务清理评论与 Redis 点赞集合；关注流支持已删笔记空页游标自动推进。
      </p>
    </td>
  </tr>
</table>

---

### 二、优惠券秒杀

<table>
  <tr>
    <td align="center" valign="top" width="33%">
      <img src="./docs/readme/04-seckill-before.png" alt="商户详情与秒杀券展示" width="230" />
      <p align="left">
        <b>页面路径：</b><code>/shop-detail.html?id=1</code>（接口 <code>GET /shop/{id}</code>、<code>GET /voucher/list/{shopId}</code>）<br/>
        <b>用户操作：</b>进入商户详情页查看普通代金券与限时秒杀券面额、活动时间窗及实时剩余库存（100 张）。<br/>
        <b>技术点：</b><code>VoucherMapper.xml</code> 通过 <code>LEFT JOIN tb_seckill_voucher</code> 联合返回普通券与秒杀库存；上架秒杀券（<code>POST /voucher/seckill</code>）同步将库存预热写入 Redis <code>seckill:stock:{voucherId}</code>。
      </p>
    </td>
    <td align="center" valign="top" width="33%">
      <img src="./docs/readme/05-seckill-success.png" alt="秒杀下单成功返回订单ID" width="230" />
      <p align="left">
        <b>页面路径：</b><code>/shop-detail.html?id=1</code>（接口 <code>POST /voucher-order/seckill/{id}</code>）<br/>
        <b>用户操作：</b>点击「限时抢购」发起秒杀，前端即时收到全局唯一订单号 <code>675846729324560400</code> 并刷新剩余库存为 <code>99 张</code>（无独立订单查询页，下单结果以订单 ID 回显为准）。<br/>
        <b>技术点：</b>通过 <code>RedisIdWorker</code>（时间戳左移 32 位 + Redis 自增）生成分布式唯一订单 ID；<code>seckill.lua</code> 原子执行库存扣减、用户标记与 <code>XADD stream.orders</code> 入队；后台消费者组 <code>g1/c1</code> 异步拉流，配合 Redisson 分布式锁与乐观锁 <code>stock &gt; 0</code> 落库并 <code>XACK</code>。
      </p>
    </td>
    <td align="center" valign="top" width="33%">
      <img src="./docs/readme/06-seckill-dedup.png" alt="一人一单防重复下单" width="230" />
      <p align="left">
        <b>页面路径：</b><code>/shop-detail.html?id=1</code>（接口 <code>POST /voucher-order/seckill/{id}</code>）<br/>
        <b>用户操作：</b>同一用户再次点击同一张秒杀券，请求被快速拦截并返回 <code>不能重复下单</code>，库存与订单数据零异常。<br/>
        <b>技术点：</b>三层防重保障——前置 <code>seckill.lua</code> 基于 Redis Set <code>seckill:order:{voucherId}</code> <code>SISMEMBER</code> 毫秒级挡回，异步消费期由 Redisson 用户级锁串行校验，数据库层通过 <code>ui_user_voucher(user_id, voucher_id)</code> 唯一索引与 <code>DuplicateKeyException</code> 捕获兜底。
      </p>
    </td>
  </tr>
</table>

---

### 三、AI 探店助手

<table>
  <tr>
    <td align="center" valign="top" width="33%">
      <img src="./docs/readme/07-ai-welcome.png" alt="AI探店助手欢迎页" width="230" />
      <p align="left">
        <b>页面路径：</b><code>/ai-chat.html</code>（接口 <code>GET /user/me</code>）<br/>
        <b>用户操作：</b>通过底部导航栏「AI助手」入口进入对话页，校验登录态后展示基于知识库构建的 4 个快捷提问胶囊。<br/>
        <b>技术点：</b>所有 <code>/ai/**</code> 接口全面复用双拦截器认证体系（<code>RefreshTokenInterceptor</code> 刷新 Redis <code>login:token:{uuid}</code> TTL + <code>LoginInterceptor</code> 鉴权），并按用户 ID 实施每分钟 10 次 Redis 滑动限流（<code>ai:rate:limit:{userId}</code>）。
      </p>
    </td>
    <td align="center" valign="top" width="33%">
      <img src="./docs/readme/08-ai-shop-rag.png" alt="AI探店助手RAG流式推荐" width="230" />
      <p align="left">
        <b>页面路径：</b><code>/ai-chat.html</code>（接口 <code>POST /ai/chat/stream</code>）<br/>
        <b>用户操作：</b>点击「运河上街人均100以内有哪些推荐餐厅？」，后端实时流式透传 RAG 检索与本地大模型生成的结构化餐厅推荐。<br/>
        <b>技术点：</b>采用 **BFF 代理模式** 对接本地 MaxKB v3（Ollama <code>qwen3:8b</code> + 商户/笔记/规则 RAG 知识库），<code>MaxKbClient</code> 过滤思考标签与过程节点并仅提取 <code>TEXT</code> 增量，通过有界线程池 <code>sseExecutor</code> + Spring <code>SseEmitter</code> 输出 <code>message / done / error</code> 事件，异常时优雅降级不拖垮主业务。
      </p>
    </td>
    <td align="center" valign="top" width="33%">
      <img src="./docs/readme/09-ai-rule-rag.png" alt="AI探店助手会话重置与规则问答" width="230" />
      <p align="left">
        <b>页面路径：</b><code>/ai-chat.html</code>（接口 <code>DELETE /ai/chat/session</code>、<code>POST /ai/chat/stream</code>）<br/>
        <b>用户操作：</b>点击「新对话」清空上下文后，提问「秒杀券一个人能抢几张？」，精准返回平台限购与防重规则。<br/>
        <b>技术点：</b>后端以用户维度在 Redis 托管 MaxKB <code>chat_id</code>（<code>ai:chat:session:{userId}</code>，30 分钟滑动续期，失效时自动重建重试）；<code>DELETE /ai/chat/session</code> 幂等清理会话缓存，下次提问自动分配全新上下文。
      </p>
    </td>
  </tr>
</table>

---

## 技术栈与核心模块

| 组件 | 版本 / 说明 |
|---|---|
| 核心框架 | Java 8 目标（JDK 17 构建）、Spring Boot `2.3.12.RELEASE` |
| 持久层 | MyBatis-Plus `3.4.3`、MySQL 8 / 5.7（`mysql-connector-java 5.1.47`） |
| 缓存与并发 | Spring Data Redis + Lettuce（`commons-pool2`）、Redisson `3.16.3`、Lua 原子脚本、Redis Stream |
| AI RAG 能力 | MaxKB v3（Docker `18080`）+ Ollama 本地大模型（`qwen3:8b`）、Spring `SseEmitter` |
| 常用工具 | Hutool `5.7.17`、Lombok、AspectJ |

```text
src/main/java/com/hmdp
├── HmDianPingApplication.java   启动类（@MapperScan、@EnableAspectJAutoProxy(exposeProxy=true)）
├── config/                      MvcConfig（双拦截器）、MybatisConfig、RedissonConfig、MaxKbProperties、WebExceptionAdvice
├── controller/                  Shop / ShopType / Voucher / VoucherOrder / Blog / BlogComments / Follow / User / Upload / AiChat
├── service/ + service/impl/     核心业务逻辑（缓存、秒杀消费者、两级评论、关注流、AI 流式转发与限流降级）
├── mapper/                      MyBatis-Plus Mapper + VoucherMapper.xml
├── entity/ & dto/               tb_* 表实体、Result、UserDTO、ScrollResult、AiChatRequest/Response
└── utils/                       CacheClient、RedisIdWorker、SimpleRedisLock、MaxKbClient、拦截器与常量
```

---

## 快速启动

### 1. 准备外置配置

将 [config/application.yaml.example](./config/application.yaml.example) 复制为 `config/application.yaml`（已在 `.gitignore` 中忽略，**切勿提交真实密码或密钥**），填写本机 MySQL、Redis 及 MaxKB 应用 ID；MaxKB API Key 推荐通过环境变量 `MAXKB_API_KEY` 注入。

### 2. 编译与运行

```powershell
# 编译打包（JDK 17 需覆盖 Lombok 版本）
$env:JAVA_HOME = "<你的 JDK 17 路径>"
mvn -Dlombok.version=1.18.48 -DskipTests package

# 注入 MaxKB API Key 并启动服务（默认端口 8081）
$env:MAXKB_API_KEY = "<你的 MaxKB 应用 API Key>"
java -Dfile.encoding=UTF-8 -jar target/hm-dianping-0.0.1-SNAPSHOT.jar
```

> 启动前请确认 MySQL、Redis（`RedissonClient` 启动建连；秒杀需确保 `stream.orders` 消费者组 `g1` 存在）以及 MaxKB（若使用 AI 探店助手）处于运行状态。
