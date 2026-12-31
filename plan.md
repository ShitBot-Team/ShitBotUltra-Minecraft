# ShitBotUltra Minecraft 计划

状态：多平台 Maven 工程已实现（`common`、`bukkit`、`velocity`、`bungee`、`nukkit`），基于本地 `libs/ultra-minecraft-api-*.jar` 构建；仅余需维护者提供外部资源的两项可选集成（AuthMe API JAR 与 bStats 项目 ID）。

## 定位与语言

使用 **Java + Maven 多模块**，根包固定为 `shitbotteam.ultra.minecraft`。平台入口分别为 `.bukkit`、`.velocity`、`.bungee`、`.nukkit`；公共 `.api` 与通信 `.bridge` 由独立 [ShitBotUltra-MC-API](https://github.com/ShitBot-Team/ShitBotUltra-MC-API) 依赖提供，本仓库不再建立重复的 bridge-api / bridge-common 通信模块。

JAR 是游戏侧薄适配器：监听事件并转发给 Core，按请求采集游戏数据，在正确线程应用 Core 的授权结果和执行游戏动作。群命令业务、机器人连接、SQL 存储与图片渲染由 Core 处理。

## 组件范围

| 范围 | 本仓库责任 |
| --- | --- |
| 连接 | 调用独立 MC API 客户端完成身份认证、握手、能力协商与有界重连，平台层负责配置与生命周期 |
| 事件与快照 | 采集登录、退出、聊天、状态、背包等平台数据，按协议标记来源与事件标识 |
| 游戏动作 | 按能力和权限限制执行游戏操作，处理超时与结果未知，不盲目重发有副作用的命令 |
| 调度 | 将平台对象访问切回正确线程；Folia 按实体 / 区域调度，不阻塞游戏线程等待网络 |
| 登录与状态缓存 | 应用 Core 决策，保留明确期限的必要状态；断线策略按公共协议实施，不另造白名单数据库 |
| 插件 API | 依赖并提供独立 MC API 的公共服务，集中对接主程序；明确离线、超时、取消与回调线程语义 |
| bStats | Bukkit、BungeeCord、Velocity 使用各自官方集成与 Ultra 独立 ID；缺少 ID 时不上报 |

所有协议字段、消息顺序、登录策略、代理与后端去重规则统一在 Core 文档维护，本仓库不创建另一份协议。

## 本仓库任务

1. [已完成] 落地 `common` 公共层与 `bukkit`（兼容 1.7.10–26.4 与 Folia 异步调度）、`velocity`、`bungee`、`nukkit` 四个平台适配器。
2. [已完成] 对齐独立 `ShitBotUltra-MC-API` 依赖与统一 `<revision>` 版本管理，各平台独立产出 Shade JAR（重定位 `gson`，保留公共 `shitbotteam.ultra.minecraft.api`）。
3. [已完成] 打通聊天转发、账号绑定登录准入、会话生命周期上报、背包快照、TPS/MSPT/JVM/系统遥测、权限检查与占位符解析（Bukkit 可选 PlaceholderAPI）。
4. [待外部资源] 维护者提供 bStats 项目 ID 后接入对应平台统计，保留全局与项目关闭方式。Nukkit-MOT 的统计接入方式待确认，不冒用 Bukkit 身份。
5. [待外部资源] Bukkit 模块已预留 `AuthMeHook`（默认 `WIRED = false`），待维护者放入 AuthMe JAR 后启用 `password.reset` / `password.change` 联动。
6. [已完成] 实现版本与协议兼容提示（`/sbu status`、日志告警、破坏性不兼容阻止盲目重连）。
7. [已完成] 补全 `common` / `bukkit` / `velocity` / `bungee` / `nukkit` 单元测试及跨平台 Maven CI JAR 校验（重定位、许可证声明、描述文件过滤、`slf4j` 排除）。

Maven 坐标、平台模块目录与产物名称以 Core 的结构文档为准；这里不提前生成工程骨架或承诺兼容结果。普通版作为迁移参考，复用其代码时遵守原许可与版权声明。

## 公共文档引用

- [总体规划](https://github.com/ShitBot-Team/ShitBotUltra/blob/main/docs/plan/01-总体规划.md)：组件边界、语言、进程与阶段。
- [仓库结构与开发规范](https://github.com/ShitBot-Team/ShitBotUltra/blob/main/docs/plan/02-仓库结构与开发规范.md)：Java 包名、Maven 模块、平台依赖与产物。
- [协议配置与迁移](https://github.com/ShitBot-Team/ShitBotUltra/blob/main/docs/plan/03-协议配置与迁移.md)：Bridge、普通版能力迁移、登录、去重和 bStats。
- [思维导图](https://github.com/ShitBot-Team/ShitBotUltra/blob/main/docs/plan/04-思维导图.md)：五仓库关系。
- [扩展接口与数据导入](https://github.com/ShitBot-Team/ShitBotUltra/blob/main/docs/plan/06-扩展接口与数据导入.md)：独立 Java API、图片接口、平台中立消息与导入边界。
- [MC API 计划](https://github.com/ShitBot-Team/ShitBotUltra-MC-API/blob/main/plan.md)：公共 Java 依赖与主程序通信客户端。
- [公共代理规范](https://github.com/ShitBot-Team/ShitBotUltra/blob/main/AGENTS.md)与[贡献指南](https://github.com/ShitBot-Team/ShitBotUltra/blob/main/CONTRIBUTING.md)：工作范围、提交格式、签名与 PR；本地 AGENTS.md 为直接入口。

公共文档不在本仓库复制。许可证为 [AGPL-3.0-only](LICENSE)，统一说明见 [Core 许可证说明](https://github.com/ShitBot-Team/ShitBotUltra/blob/main/docs/licensing.md)。README 后续再写；后续实现范围由维护者指定，测试由维护者自行安排。
