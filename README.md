# ShitBotUltra Minecraft

连接 `ShitBotUltra Core` 的多平台 Minecraft 薄适配插件工程（基于 [ShitBotUltra-MC-API](https://github.com/ShitBot-Team/ShitBotUltra-MC-API)）。

## 支持平台与产物

| 模块 | 产物 | Java 目标 | 兼容说明 |
| --- | --- | --- | --- |
| `bukkit` | `ShitBotUltra-Bukkit-<ver>.jar` | Java 8 | Bukkit / Spigot / Paper / Folia **1.7.10 – 26.4**（反射兼容旧版 `Player[]` `getOnlinePlayers()`、1.9+ 副手、1.13+ 材质键与耐久、Folia 区域/实体调度器、原生 TPS/MSPT 及采样兜底） |
| `velocity` | `ShitBotUltra-Velocity-<ver>.jar` | Java 21 | Velocity 3.x 代理（异步 `LoginEvent` 准入、进退、聊天、广播、踢人、命令、权限与 JVM/系统遥测；不声明 `inventory.read` / `placeholder.resolve`） |
| `bungee` | `ShitBotUltra-Bungee-<ver>.jar` | Java 8 | BungeeCord / Waterfall 代理（异步 `LoginEvent` 准入、进退、聊天、广播、踢人、命令、权限与 JVM/系统遥测） |
| `nukkit` | `ShitBotUltra-Nukkit-<ver>.jar` | Java 17 | Nukkit-MOT（异步预登录、进退、聊天、背包快照、TPS/JVM/系统遥测、命令、踢人、广播与权限） |

共享逻辑位于 `common` 模块，不会作为独立插件发布。

## 本地导入 `MC-API`（`libs/`）与统一版本号

- **插件版本统一管理**：所有子模块（`common`、`bukkit`、`velocity`、`bungee`、`nukkit`）、插件描述文件（`plugin.yml` / `velocity-plugin.json` / `bungee.yml`）、产物名及运行时 `PluginInfo.VERSION` 统一由根 `pom.xml` 的 `<revision>` 控制（配合 `flatten-maven-plugin`）；发版时无需改 POM，直接传 `-Drevision=<version>` 即可：

```bash
mvn -B -ntp "-Drevision=1.0.0" verify
```

- **本地导入 `MC-API`**：构建直接读取 `libs/ultra-minecraft-api-${mc-api.version}.jar`（无需等待公共 Maven 仓库），并由 `common` 显式引入 `gson` 进行 Shade 打包与重定位（WebSocket 与 YAML 均为纯 Java 零依赖实现）：

1. 在 `../ShitBotUltra-MC-API` 执行 `mvn -B -ntp clean verify`（或 `install`）。
2. 将 `../ShitBotUltra-MC-API/target/ultra-minecraft-api-<version>.jar` 复制到 `libs/`。
3. 若版本号变化，更新根 `pom.xml` 的 `<mc-api.version>`。
4. 执行完整构建与测试：

```bash
mvn -B -ntp verify
```

## 快速配置

首次启动会在 `plugins/ShitBotUltra/config.yml`（Velocity 为 `plugins/shitbotultra/config.yml`）生成默认配置，填写与 Core 一致的 `core.endpoint`、`node-id`、`network-id`、`server-id`、`identity-mode` 与 `token`（也支持环境变量 `SBU_NODE_TOKEN`），然后执行：

- `/sbu status` — 查看连接状态、Core 版本、MC API 版本、兼容性结论（最新 / 兼容 / 可更新 / 不适配·需更新）与已注册能力
- `/sbu reload` — 重新读取配置并重连 Core（需 `shitbotultra.admin` 权限）

## AuthMe 对接预留

Bukkit 模块已内置 [AuthMeHook.java](bukkit/src/main/java/shitbotteam/ultra/minecraft/bukkit/auth/AuthMeHook.java)（实现公共 `AuthProvider` 接口），当前默认 `WIRED = false` 且 `actions.password-reset` / `password-change` 默认关闭，避免未接入时误向 Core 声明能力。

完成 AuthMe 联动时只需：
1. 将 AuthMe JAR 放入 `libs/` 并在 `bukkit/pom.xml` 中以 `provided` / `system` 引入。
2. 在 `AuthMeHook` 中调用 `AuthMeApi.getInstance()` 完成 `isRegistered` → `changePassword` → 在线时可选 `forceLogout`（**严禁**将明文密码输出到日志或控制台命令）。
3. 将 `AuthMeHook.WIRED` 设为 `true`，并在 `config.yml` 开启 `actions.password-reset` 与 `actions.password-change`。

## 许可证

本项目采用 [AGPL-3.0-only](LICENSE) 许可；打包依赖说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
