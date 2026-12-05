# AGENTS.md

- **Repository**: `ShitBot-Team/ShitBotUltra-Minecraft`
- **Component**: `shitbotteam.ultra.minecraft` (Java multi-module platform adapters: `.bukkit`, `.velocity`, `.bungee`, `.nukkit`)
- **Status**: **Unimplemented (planning docs + baseline CI/release workflow templates only).** Do not scaffold Maven modules or Java code unless explicitly requested.
- **License**: `AGPL-3.0-only` (`ShitBot-Team and contributors`)
- **Org Rules**: Read `../ShitBotUltra/AGENTS.md` (or upstream `ShitBot-Team/ShitBotUltra/blob/main/AGENTS.md`). `AGENTS.md` is the only agent file; do not recreate `agent.md`.

## 1. Current Contents & Scope

- `plan.md` — Planned platform adapters (Paper/Folia, Velocity, BungeeCord, Nukkit-MOT), scheduling, bStats, and MC API dependency rules
- `.github/workflows/{ci.yml,publish-release.yml}` — Baseline checks while unimplemented; Maven multi-platform `ShitBotUltra-*.jar` build/release steps activate once `pom.xml` lands
- `LICENSE` — Full `AGPL-3.0-only` license

## 2. Architecture Boundaries (For Future Implementation)

- Platform plugins are thin adapters calling `ShitBotUltra-MC-API` (`shitbotteam.ultra.minecraft.api` / `.bridge`); never re-implement bridge sockets/codecs, bot protocols, JDBC databases, or image rendering inside plugin JARs.
- Respect per-platform threading/schedulers (including Folia entity/region schedulers) and target Java baselines without accidentally breaking older platform JARs.
- Follow `../ShitBotUltra/AGENTS.md` for Git commits, PR issue linking, and licensing.
