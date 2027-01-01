# ShitBotUltra Minecraft 插件

装在 Minecraft 服务器 `plugins/` 里的连接插件，用来把服务器连到 ShitBotUltra Core（桌面版、命令行版或独立 Core 都行）。

## 选择对应 JAR

| 服务端 | 文件名 | Java | 说明 |
| --- | --- | --- | --- |
| Bukkit / Spigot / Paper / Purpur / Folia | `ShitBotUltra-Bukkit-<版本>.jar` | Java 8+ | 支持 1.7.10 – 26.4 |
| Velocity 3.x | `ShitBotUltra-Velocity-<版本>.jar` | Java 21+ | 进服验证、在线名单、聊天、踢人、命令、权限与内存/CPU 状态（不支持背包读取和变量解析） |
| BungeeCord / Waterfall | `ShitBotUltra-Bungee-<版本>.jar` | Java 8+ | 功能与 Velocity 基本一致 |
| Nukkit-MOT | `ShitBotUltra-Nukkit-<版本>.jar` | Java 17+ | 进服验证、聊天、背包快照、TPS / 内存状态、命令、踢人与权限 |

## 配置

把对应 JAR 放进 `plugins/`，启动一次生成 `plugins/ShitBotUltra/config.yml`（Velocity 在 `plugins/shitbotultra/config.yml`）。

先去 Core 网页后台“连接与路由 → 服务器管理”建好节点（所属群组在“服务器群组”里看），然后把下面各项填成和 Core 一样：

```yaml
core:
  endpoint: "ws://127.0.0.1:17880/bridge/v1" # 本机用 ws://；远程需 Core 配好 TLS 后用 wss://
  node-id: "survival"
  network-id: "main"
  server-id: "survival"
  identity-mode: "offline"   # online=正版 / forwarded=代理转发(Bungee或Velocity) / offline=离线
  token: "填写 Core 生成的节点令牌"           # 也可以留空改用环境变量 SBU_NODE_TOKEN

roles:
  session-authority: true    # 单服设 true；群组服只在代理端设 true，子服设 false
```

Core 配置里的 `session_authority` 和这里的 `session-authority` 是同一个开关。保存后执行：

- `/sbu status`：查看连接状态、版本兼容性与开启的能力
- `/sbu reload`：重新读取配置并重连

两个命令都需要 `shitbotultra.admin`（默认 OP）。

官方 Bukkit 插件目前尚未接通 AuthMe 密码重置（`actions.password-reset` 和 `password-change` 默认关闭）。

## 构建与 AuthMe 预留（开发者）

构建直接读取 `libs/` 下的 `ultra-minecraft-api-${mc-api.version}.jar`（更新方式见 [libs/README.md](libs/README.md)）：

```bash
mvn -B -ntp verify
```

发版时所有子模块统一由根 `pom.xml` 的 `<revision>` 控制，传 `-Drevision=<版本>` 即可：`mvn -B -ntp "-Drevision=1.0.0" verify`。

Bukkit 侧预留了 [AuthMeHook.java](bukkit/src/main/java/shitbotteam/ultra/minecraft/bukkit/auth/AuthMeHook.java)（默认 `WIRED = false`）。要接通 AuthMe 时，把 AuthMe JAR 放进 `libs/`，在 `AuthMeHook` 调用 `AuthMeApi.getInstance()` 实现改密（不要把明文密码输出到日志或命令），然后把 `WIRED` 设为 `true` 并开启对应配置开关。

许可证为 [AGPL-3.0-only](LICENSE)，依赖声明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
