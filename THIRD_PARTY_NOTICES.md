# Third-Party Notices

ShitBotUltra Minecraft is licensed under **AGPL-3.0-only** (`Copyright (C) 2026 ShitBot-Team and contributors`).

Bundled runtime dependencies (shaded and relocated into `shitbotteam.ultra.minecraft.lib.*`):

- **ShitBotUltra-MC-API** (`shitbotteam.ultra:ultra-minecraft-api`) — AGPL-3.0-only (full notices retained under `META-INF/shitbotultra/`). Includes a pure-Java RFC 6455 WebSocket transport (no OkHttp/Okio/Kotlin).
- **Gson** (`com.google.code.gson:gson`) — Apache-2.0.

Compile-only (`provided`) platform APIs are NOT redistributed inside plugin JARs:

- Spigot API (`org.spigotmc:spigot-api`)
- Velocity API (`com.velocitypowered:velocity-api`)
- BungeeCord API (`net.md-5:bungeecord-api`)
- Nukkit-MOT API (`com.nukkit-mot:nukkit-mot`)
