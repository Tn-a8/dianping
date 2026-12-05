# 项目长期备忘

## 用户约定
- **不要顺手加功能。** 改前端时只做用户点名要的改动，原版没有的行为（新按钮、本地存储、分享、搜索跳转等）一律不加；发现原版 bug 先告知，不要擅自修。
- 用户用中文交流。

## 项目事实
- 后端：`D:/develop/hm-dianping`（Spring Boot，黑马点评）。
- 前端：`D:/develop/nginx-1.18.0/html/hmdp/`（Vue2 + Element UI 移动端 H5），是独立 git 仓库（Gitee huyi612/hmdp-web），不在后端工程内；改版前备份在 `html/hmdp-backup/`。
- 前端风格：目前是**原版**（主题色 #ff6633）。2026-11-30 做过方案 B（Apple iOS 风）改版，用户随后要求整体回退；改版文件留在 `D:/develop/hm-dianping/design-preview/hmdp-apple-version/`（20 个文件，含 js/icons.js），设计预览与截图也在 `design-preview/`。
- 接口返回统一为 `{success, data, errorMsg}`，前端 `js/common.js` 拦截器拆包。
- 依赖：Redis 在虚拟机 <REDIS_HOST>:6379；本机没有 mvn。后端起不来时用 node 模拟接口验证前端。
