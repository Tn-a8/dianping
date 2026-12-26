# agent.md

本文件面向在本仓库工作的 AI 编码助手（Claude Code / Cursor / Copilot 等）。开始改代码前先读一遍，按这里的约定执行；与用户当轮指令冲突时，以用户指令为准。

---

## 1. 项目是什么

黑马点评（hmdp）后端：一个本地生活类 Demo，包含商户浏览、优惠券秒杀、探店笔记、点赞、关注、签到等功能，重点演示 Redis 在实际业务中的用法（缓存、分布式锁、Lua 原子脚本、Stream 消息队列、BitMap、ZSet 滚动分页）。

- 语言/框架：Java 8 语法目标，Spring Boot 2.3.12
- 构建产物：`target/hm-dianping-0.0.1-SNAPSHOT.jar`
- 服务端口：`8081`，无 context-path
- 远程仓库：`git@github.com:Tn-a8/dianping.git`（私有），主分支 `main`

前端不在本仓库：`D:\develop\nginx-1.18.0\html\hmdp\`（Vue2 + Element UI 移动端 H5，独立 git 仓库），由 nginx 监听 `8080`，`/api` 反代到 `http://backend`（即 8081）。

## 2. 快速命令

本机没有独立安装 mvn，用 IDEA 自带的 Maven；JDK 用 17，同时要覆盖 lombok 版本（否则注解处理器与 JDK 17 不匹配）：

```powershell
$env:JAVA_HOME = "D:\jdk-17\jdk-17.0.19+10"
& "D:\IntelliJ IDEA 2026.1.3\plugins\maven\lib\maven3\bin\mvn.cmd" `
  -f "D:\develop\hm-dianping\pom.xml" "-Dlombok.version=1.18.48" "-DskipTests" package
```

运行：

```powershell
java -jar D:\develop\hm-dianping\target\hm-dianping-0.0.1-SNAPSHOT.jar
```

测试：`src/test` 里含手动执行的数据装载用例（`saveShop`，跑测试需要 Redis 可用）及业务单元测试；秒杀、缓存等核心链路改完仍需结合联调验证。

## 3. 技术栈

| 组件 | 版本 / 说明 |
|---|---|
| Spring Boot | 2.3.12.RELEASE（Spring 5.2.15） |
| MyBatis-Plus | 3.4.3，分页插件在 `MybatisConfig` |
| MySQL 驱动 | `mysql:mysql-connector-java:5.1.47`（`com.mysql.jdbc.Driver`） |
| Redis 客户端 | spring-data-redis + Lettuce（连接池 commons-pool2） |
| 分布式锁 | Redisson 3.16.3 |
| 工具 | Hutool 5.7.17、Lombok、AspectJ |

## 4. 目录结构

```
src/main/java/com/hmdp
├── HmDianPingApplication.java   启动类（@MapperScan、@EnableAspectJAutoProxy(exposeProxy=true)）
├── config/                      MvcConfig（拦截器注册）、MybatisConfig、RedissonConfig、WebExceptionAdvice
├── controller/                  Shop / ShopType / Voucher / VoucherOrder / Blog / BlogComments / Follow / User / Upload
├── service/ + service/impl/     业务实现，均继承 ServiceImpl<Mapper, Entity>
├── mapper/                      MyBatis-Plus BaseMapper，VoucherMapper 另有 XML
├── entity/                      tb_* 表映射，Lombok @Data + @Accessors(chain=true)
├── dto/                         Result、UserDTO、LoginFormDTO、ScrollResult
└── utils/                       CacheClient、RedisIdWorker、SimpleRedisLock、拦截器、UserHolder、常量
src/main/resources
├── application.yaml             端口、数据源、Redis、Jackson、日志级别
├── seckill.lua / unlock.lua     秒杀原子脚本、锁释放脚本
├── db/hmdp.sql                  建表 + 初始数据（含 14 家店铺、优惠券、笔记）
└── mapper/VoucherMapper.xml     queryVoucherOfShop（LEFT JOIN 秒杀库存）
```

## 5. 配置与外部依赖

| 依赖 | 地址 | 备注 |
|---|---|---|
| MySQL | `127.0.0.1:3306/hmdp`（账密见本地外置配置或环境变量） | `serverTimezone=UTC`，环境变量 `MYSQL_URL` / `MYSQL_USERNAME` / `MYSQL_PASSWORD` |
| Redis | `<REDIS_HOST>:6379`（地址与密码见本地外置配置或环境变量） | `RedissonConfig` 复用 `spring.redis.*`，环境变量 `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` |
| nginx | `D:\develop\nginx-1.18.0`，8080 | 静态资源 + `/api` 反代 |
| 图片上传目录 | `D:\develop\nginx-1.18.0\html\hmdp\imgs\` | 硬编码在 `SystemConstants.IMAGE_UPLOAD_DIR` |

注意：**Redis 不通应用直接启动失败**（`RedissonClient` Bean 在启动时建连）。敏感配置统一通过环境变量或项目根目录 `config/application.yaml`（启用 `rocketmq` profile 时另配 `config/application-rocketmq.yaml`，模板见同目录 `.example`，真实文件已被 `.gitignore` 忽略）注入，**严禁将明文密码、内网 IP 或真实密钥提交入库**。

## 6. 接口约定

- 统一返回 `Result{success, errorMsg, data, total}`，`application.yaml` 里 `default-property-inclusion: non_null`，空字段不会出现在 JSON 里。
- `WebExceptionAdvice` 只兜 `RuntimeException`，统一返回 HTTP 200 + `{"success":false,"errorMsg":"服务器异常"}`。**HTTP 200 不代表成功，要看 success 字段。**
- 未登录时 `LoginInterceptor` 只返回 401 状态码，没有响应体；前端 `js/common.js` 拦截器据此跳登录页。
- 分页参数统一用 `current`（从 1 开始），页大小取 `SystemConstants.DEFAULT_PAGE_SIZE=5` 或 `MAX_PAGE_SIZE=10`。

## 7. 认证机制

- 登录：`POST /user/code?phone=` 生成验证码写 `login:code:{phone}`（2 分钟）；`POST /user/login` 校验后写 `login:token:{uuid}` 的 Hash，返回 token 字符串。
- 请求头 `authorization: <token>`；`RefreshTokenInterceptor`（order=0）解析 Hash → `UserHolder`（ThreadLocal）→ 刷新 TTL（36000 分钟），`afterCompletion` 清理 ThreadLocal。
- `LoginInterceptor`（order=1）只做“ThreadLocal 里有没有用户”的判断；白名单在 `MvcConfig#addInterceptors`（`/shop/**`、`/voucher/**`、`/shop-type/**`、`/blog/hot`、`/user/code`、`/user/login`）。
- 需要登录的接口里取用户一律 `UserHolder.getUser()`，**不要从参数或请求头自己解析 token**。

## 8. 核心链路

- **缓存**：`CacheClient` 提供 `queryWithPassThrough`（空值缓存防穿透）、`queryWithMutex`、`queryWithLogicalExpire`。`ShopServiceImpl.queryById` 当前只启用穿透方案；店铺类型缓存在 `ShopTypeServiceImpl`（单 key `cache:shop:type:`）。更新店铺时删缓存，不更新缓存。
- **秒杀**：`POST /voucher-order/seckill/{id}` → `seckill.lua`（校验库存、`sismember` 一人一单、`incrby` 扣减、`sadd` 记录用户、`xadd stream.orders`）→ 返回订单 id；后台单线程消费者 `XREADGROUP GROUP g1 c1` 读流 → `createVoucherOrder`（加 Redisson 用户锁、DB 查重、`stock-1`、写订单）→ `XACK`。
- **ID 生成**：`RedisIdWorker`，时间戳左移 32 位 + Redis 自增。
- **点赞**：DB `liked` 计数 + `blog:liked:{id}` ZSet（score 为时间戳），前 5 名按 ZSet 顺序查用户。
- **关注**：`tb_follow` 双向记录，发笔记时推送到粉丝 `feed:{userId}` ZSet，`/blog/of/follow` 按 score 滚动分页。
- **签到**：`sign:{userId}:yyyyMM` BitMap，`setBit(day-1)`，`bitField` 取本月并统计连续天数。

## 9. 已知问题（改代码前先看）

以下为当前仍未解决的已知缺陷（原清单中其余问题已于 2026-12-21 ~ 2026-12-24 分三批修复，详见 `docs/待修复bug清单.md`），修之前先和用户确认优先级；**不要把它们当成“设计如此”而绕过**。

1. `/shop/**`、`/voucher/**` 仍在 `LoginInterceptor` 白名单内，`POST/PUT /shop`、`POST /voucher`、`POST /voucher/seckill` 匿名可调（计划随 `docs/后台管理技术方案.md` 迁至 `/admin/**` 后统一收口；`/upload/**` 鉴权与路径穿越已修复）。
2. `tb_follow` 尚无 `(user_id, follow_user_id)` 唯一索引，“关注去重”仍依赖业务与 Redis（`tb_voucher_order` 已补 `ui_user_voucher(user_id, voucher_id)` 且代码已捕获 `DuplicateKeyException`）。
3. `BlogServiceImpl.queryBlogUser` 存在列表查询 N+1（用户不存在 NPE 已判空修复）。

## 10. 编码约定

- 包分层照现有结构走：Controller 只做参数接收和转发，业务写在 `service/impl`，SQL 优先用 MyBatis-Plus 链式 `query()/update()/lambdaQuery()`，复杂 SQL 才写 XML。
- 实体类保持 Lombok `@Data + @EqualsAndHashCode(callSuper=false) + @Accessors(chain=true)`；表字段用 `@TableField(exist = false)` 标记非表字段。
- 返回值统一 `Result.ok(...)` / `Result.fail("中文提示")`，不要抛裸异常给前端。
- 注释用中文，保留方法头部的 `/** */` 说明；不要为了“看起来整洁”删除现有中文注释。
- 新增 Redis key 一律走 `RedisConstants` 常量，不要写裸字符串；TTL 统一用 `TimeUnit` 显式指定。
- 不引入新依赖、不改 Spring Boot 大版本；确有需要先征得用户同意。
- 行宽不强制，但避免超长链式调用堆叠，拆成 `QueryWrapper` 变量更易读。

## 11. Agent 行为准则

- **只做用户点名要的改动。** 不顺手重构、不顺手加功能、不顺手“修”用户没提的 bug——发现问题先说明，等确认。
- 改前端时只做视觉层，原版没有的交互一律不加（搜索跳转、分享、本地存储、收藏等）。
- 不动数据库结构、不删数据，除非用户明确要求；涉及写库先说明影响面，必要时先导出备份。
- 不用 `git push --force`、不重写历史、不提交 `target/`、`.idea/`、日志文件。
- 需要验证时优先：编译 → 启动 → 用 curl/Invoke-RestMethod 打接口；涉及秒杀要先确认 Redis 里 `stream.orders` 的消费者组存在。
- 回复用中文，改动前列出“要改哪几个文件、分别改什么”，改完给出可复现的验证步骤。

## 12. Git

- 主分支 `main`，远程 `origin`（SSH）。仓库级配置了 `core.sshCommand` 指向系统 ssh 并带保活参数，PowerShell 里直接 `git push` 即可。
- 提交信息用中文，动词开头，一次提交只做一件事；示例：`修复秒杀 Lua 库存键缺失导致的 500`。
- 本机 git 会提示 `LF will be replaced by CRLF`，属正常现象，不要为此改 `core.autocrlf`。
