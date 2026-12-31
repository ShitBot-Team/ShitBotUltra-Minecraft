# AGENTS.md

- **Repository**: `ShitBot-Team/ShitBotUltra-Minecraft`
- **Component**: `shitbotteam.ultra.minecraft` (Maven multi-module: `common`, `bukkit`, `velocity`, `bungee`, `nukkit`)
- **Status**: Implemented multi-module Maven adapter framework backed by local `libs/ultra-minecraft-api-*.jar`.
- **License**: `AGPL-3.0-only` (`ShitBot-Team and contributors`)
- **Org Rules**: Read `../ShitBotUltra/AGENTS.md` (or upstream `ShitBot-Team/ShitBotUltra/blob/main/AGENTS.md`). `AGENTS.md` is the only agent file; do not recreate `agent.md`.

## 1. Repository Map

- `pom.xml` — Parent POM defining `<revision>` (single source of truth for all modules, descriptors, JAR names, and filtered `PluginInfo.VERSION` via `flatten-maven-plugin`), `<mc-api.version>`, `<mc-api.jar>`, platform API versions (`provided`), and `maven-shade-plugin` relocation (`com.google.gson` → `shitbotteam.ultra.minecraft.lib.gson`)
- `libs/ultra-minecraft-api-*.jar` — Compiled `ShitBotUltra-MC-API` JAR loaded directly from `libs/` (pure-Java RFC 6455 WebSocket; keep `gson` explicit in `common/pom.xml` so Shade bundles it)
- `common/` (`Java 8`) — Platform-agnostic `BridgeConfig`, `SimpleYamlConfig` (zero-dependency safe 2-level parser), `PluginInfo`, `BridgeService`, `HostCallbacks`, `AuthProvider`, `JvmTelemetry`, `CoreVersionAdvice`, `CommandText`, default `config.yml`; unpacks `${mc-api.jar}` during `process-classes`
- `bukkit/` (`Java 8`) — Single-JAR adapter for Bukkit/Spigot/Paper/Folia **1.7.10–26.4** (`BukkitCompat`, `BukkitSchedulerAdapter`, `BukkitTpsMonitor`, `BukkitInventoryReader`, `BukkitPermissionResolver`, `BukkitPlaceholderResolver`, `auth/AuthMeHook`)
- `velocity/` (`Java 21`) — Velocity 3.x proxy adapter (excludes `org.slf4j:*` during shade)
- `bungee/` (`Java 8`) — BungeeCord / Waterfall proxy adapter
- `nukkit/` (`Java 17`) — Nukkit-MOT adapter (with inventory snapshots and real `getTicksPerSecondAverage()`)
- `.github/workflows/{ci.yml,publish-release.yml}` — Cross-platform `mvn verify` and GitHub Release publishing (excludes `ultra-minecraft-common-*.jar`)

## 2. Build & Verification Commands

```bash
mvn -B -ntp verify
```

> When updating `ShitBotUltra-MC-API`, rebuild it first, copy the new JAR into `libs/`, and update `<mc-api.version>` in root `pom.xml` if changed.

## 3. Architecture & Hard Invariants

1. **Thin adapters**: Never re-implement bridge sockets/codecs, bot protocols, JDBC databases, or image rendering inside plugin JARs. Reuse `BridgeService` and `ShitBotUltra-MC-API`.
2. **Bukkit 1.7.10–26.4 & Folia safety**: Always access `Bukkit.getOnlinePlayers()` via `BukkitCompat.onlinePlayers()` (1.7.10 returns `Player[]`, 1.8+ returns `Collection`), guard 1.9+/1.11+/1.13+ APIs reflectively, avoid mandatory `api-version` in `plugin.yml`, and dispatch main/region/entity work via `BukkitSchedulerAdapter`.
3. **Version, capability & AuthMe hygiene**:
   - Pass the plugin's own version via `.adapterVersion(...)` (distinct from MC API's auto-embedded `mc_api_version`); handle `INCOMPATIBLE_VERSION` without retry loops and warn on `OUTDATED`.
   - Only advertise capabilities actually supported on that platform (proxies never advertise `inventory.read`/`placeholder.resolve`; Bukkit advertises `placeholder.resolve` only when PlaceholderAPI is enabled; `password.reset`/`password.change` stay disabled until `AuthProvider.isAvailable()` is true).
   - Never log tokens, bind codes, or plaintext passwords, and never dispatch passwords via console commands.
4. **Shading & licensing**: Keep `shitbotteam.ultra.minecraft.api` public (for addons/AuthMe), relocate third-party libraries into `shitbotteam.ultra.minecraft.lib.*`, and keep `META-INF/shitbotultra/` and `META-INF/shitbotultra-minecraft/` notices intact.
5. Follow `../ShitBotUltra/AGENTS.md` for Git commits, PR issue linking, and licensing.
