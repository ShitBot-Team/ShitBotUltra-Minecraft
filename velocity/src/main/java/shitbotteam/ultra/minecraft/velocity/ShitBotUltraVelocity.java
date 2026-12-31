package shitbotteam.ultra.minecraft.velocity;

import com.google.inject.Inject;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.ResultedEvent;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.slf4j.Logger;
import shitbotteam.ultra.minecraft.api.*;
import shitbotteam.ultra.minecraft.common.*;

/** Thin Velocity proxy adapter backed by ShitBotUltra-MC-API. */
public final class ShitBotUltraVelocity implements HostCallbacks {
    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;
    private final AtomicBoolean reloading = new AtomicBoolean();
    private volatile BridgeService service;
    private volatile boolean stopping;

    @Inject
    public ShitBotUltraVelocity(ProxyServer server, Logger logger, @DataDirectory Path dataDirectory) {
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    @Subscribe
    public void onInitialize(ProxyInitializeEvent event) {
        stopping = false;
        CommandMeta meta = server.getCommandManager().metaBuilder("sbu")
                .aliases("shitbotultra")
                .plugin(this)
                .build();
        server.getCommandManager().register(meta, new SbuCommand());
        startOrReload();
    }

    private synchronized void startOrReload() {
        BridgeService previous = this.service;
        this.service = null;
        if (previous != null) {
            previous.close();
        }
        try {
            Path configFile = SimpleYamlConfig.ensureDefaultConfig(dataDirectory, getClass().getClassLoader());
            BridgeConfig cfg = SimpleYamlConfig.load(configFile);
            BridgeService next = new BridgeService(cfg, this);
            this.service = next;
            next.start();
        } catch (Throwable err) {
            logError("加载 ShitBotUltra 配置失败: " + err.getMessage());
        }
    }

    public Optional<BridgeClient> bridgeClient() {
        BridgeService current = this.service;
        return current == null ? Optional.empty() : current.client();
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent event) {
        stopping = true;
        BridgeService current = this.service;
        this.service = null;
        if (current != null) {
            current.close();
        }
    }

    @Subscribe
    public EventTask onLogin(LoginEvent event) {
        if (!event.getResult().isAllowed()) return null;
        BridgeService current = this.service;
        if (current == null) {
            event.setResult(ResultedEvent.ComponentResult.denied(Component.text("ShitBotUltra 正在启动或重载，请稍后重试")));
            return null;
        }
        if (!current.config().loginGate()) return null;
        return EventTask.withContinuation(continuation ->
                current.authorizeLogin(event.getPlayer().getUsername(), event.getPlayer().getUniqueId())
                        .whenComplete((decision, err) -> {
                            try {
                                if (err != null || decision == null || !decision.allowed()) {
                                    String msg = decision == null
                                            ? "Core 暂不可用，请稍后重试"
                                            : (decision.reason().isEmpty() ? "未通过绑定/白名单校验" : decision.reason());
                                    if (decision != null && !decision.code().isEmpty()) {
                                        msg = msg + "\n绑定验证码: " + decision.code();
                                    }
                                    event.setResult(ResultedEvent.ComponentResult.denied(
                                            LegacyComponentSerializer.legacySection().deserialize(msg)));
                                }
                                continuation.resume();
                            } catch (Throwable callbackErr) {
                                continuation.resumeWithException(callbackErr);
                            }
                        }));
    }

    @Subscribe
    public void onPostLogin(PostLoginEvent event) {
        BridgeService current = this.service;
        if (current == null) return;
        current.playerJoined(event.getPlayer().getUsername(), event.getPlayer().getUniqueId());
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        BridgeService current = this.service;
        if (current == null) return;
        current.playerLeft(event.getPlayer().getUsername(), event.getPlayer().getUniqueId());
    }

    @Subscribe(order = PostOrder.LAST)
    public void onChat(PlayerChatEvent event) {
        if (!event.getResult().isAllowed()) return;
        BridgeService current = this.service;
        if (current == null) return;
        String message = event.getResult().getMessage().orElse(event.getMessage());
        current.playerChat(event.getPlayer().getUsername(), event.getPlayer().getUniqueId(), message);
    }

    private final class SbuCommand implements SimpleCommand {
        @Override
        public void execute(Invocation invocation) {
            if (!invocation.source().hasPermission(CommandText.ADMIN_PERMISSION)) {
                invocation.source().sendMessage(Component.text(CommandText.noPermission()));
                return;
            }
            String[] args = invocation.arguments();
            if (args.length == 0 || "status".equalsIgnoreCase(args[0])) {
                invocation.source().sendMessage(Component.text(CommandText.statusLine(service)));
                return;
            }
            if ("reload".equalsIgnoreCase(args[0])) {
                if (!reloading.compareAndSet(false, true)) {
                    invocation.source().sendMessage(Component.text(CommandText.reloading()));
                    return;
                }
                invocation.source().sendMessage(Component.text(CommandText.reloading()));
                server.getScheduler().buildTask(ShitBotUltraVelocity.this, () -> {
                    try {
                        startOrReload();
                        invocation.source().sendMessage(Component.text(CommandText.reloaded(service)));
                    } catch (Throwable err) {
                        invocation.source().sendMessage(Component.text(CommandText.reloadFailed(err.getMessage())));
                    } finally {
                        reloading.set(false);
                    }
                }).schedule();
                return;
            }
            invocation.source().sendMessage(Component.text(CommandText.usage()));
        }
    }

    @Override public String platformName() { return "velocity"; }

    @Override
    public String pluginVersion() {
        return server.getPluginManager().getPlugin("shitbotultra")
                .flatMap(p -> p.getDescription().getVersion())
                .orElse(PluginInfo.VERSION);
    }

    @Override
    public String minecraftVersion() {
        String ver = server.getVersion().getVersion();
        return ver == null || ver.trim().isEmpty() ? "unknown" : TextFormat.singleLine(ver, 64);
    }

    @Override
    public boolean supportsCapability(String capability) {
        return Capabilities.CHAT_SEND.equals(capability)
                || Capabilities.PLAYER_KICK.equals(capability)
                || Capabilities.COMMAND_EXECUTE.equals(capability)
                || Capabilities.TPS_READ.equals(capability)
                || Capabilities.PERMISSION_CHECK.equals(capability);
    }

    @Override
    public void captureSnapshot(SnapshotSink sink) {
        server.getScheduler().buildTask(this, () -> {
            if (sink.isCancelled() || stopping) return;
            BridgeService current = this.service;
            if (current == null || !current.config().sessionAuthority()) {
                sink.fail();
                return;
            }
            try {
                Collection<com.velocitypowered.api.proxy.Player> all = server.getAllPlayers();
                List<Player> players = new ArrayList<>(all.size());
                for (com.velocitypowered.api.proxy.Player online : all) {
                    players.add(current.makePlayer(online.getUsername(), online.getUniqueId()));
                }
                sink.submit(players);
            } catch (Throwable err) {
                sink.fail();
            }
        }).schedule();
    }

    @Override
    public CompletionStage<Void> broadcast(GameBroadcast message, CancellationToken cancellation) {
        if (cancellation.isCancelled() || stopping) {
            return HostCallbacks.rejected("CANCELED", "Canceled before broadcast");
        }
        Component component = LegacyComponentSerializer.legacySection().deserialize(message.text());
        for (com.velocitypowered.api.proxy.Player online : server.getAllPlayers()) {
            online.sendMessage(component);
        }
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletionStage<Void> kick(GameKick kick, CancellationToken cancellation) {
        if (cancellation.isCancelled() || stopping) {
            return HostCallbacks.rejected("CANCELED", "Canceled before kick");
        }
        Optional<com.velocitypowered.api.proxy.Player> target = findPlayer(kick.player());
        if (target.isEmpty()) {
            return HostCallbacks.rejected("NOT_FOUND", "Player is not online");
        }
        target.get().disconnect(LegacyComponentSerializer.legacySection().deserialize(kick.reason()));
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletionStage<Void> executeCommand(GameCommand command, CancellationToken cancellation) {
        if (cancellation.isCancelled() || stopping) {
            return HostCallbacks.rejected("CANCELED", "Canceled before command");
        }
        return server.getCommandManager().executeAsync(server.getConsoleCommandSource(), command.command())
                .thenAccept(ok -> {
                    if (!Boolean.TRUE.equals(ok)) {
                        throw new IllegalStateException("Velocity command was not confirmed");
                    }
                });
    }

    @Override
    public CompletionStage<ServerPerformance> readPerformance(CancellationToken cancellation) {
        ServerPerformance perf = JvmTelemetry.populateSystem(ServerPerformance.builder())
                .tps(null)
                .onlinePlayers(server.getPlayerCount())
                .maxPlayers(Math.max(0, server.getConfiguration().getShowMaxPlayers()))
                .build();
        return CompletableFuture.completedFuture(perf);
    }

    @Override
    public CompletionStage<PermissionCheckResult> checkPermission(PermissionCheckRequest request, CancellationToken cancellation) {
        if (cancellation.isCancelled() || stopping) {
            return HostCallbacks.rejected("CANCELED", "Canceled");
        }
        String perm = request.effectivePermission();
        Optional<com.velocitypowered.api.proxy.Player> target = findPlayer(request.player());
        if (target.isPresent()) {
            boolean allowed = target.get().hasPermission(perm);
            return CompletableFuture.completedFuture(new PermissionCheckResult(request.player(), perm, allowed, "velocity"));
        }
        return CompletableFuture.completedFuture(new PermissionCheckResult(request.player(), perm, false, "offline"));
    }

    private Optional<com.velocitypowered.api.proxy.Player> findPlayer(Player identity) {
        if (identity.identityMode() == IdentityMode.OFFLINE) {
            Optional<com.velocitypowered.api.proxy.Player> direct = server.getPlayer(identity.name());
            if (direct.isPresent() && identity.name().equals(direct.get().getUsername())) {
                return direct;
            }
            for (com.velocitypowered.api.proxy.Player online : server.getAllPlayers()) {
                if (identity.name().equals(online.getUsername())) return Optional.of(online);
            }
            return Optional.empty();
        }
        try {
            Optional<com.velocitypowered.api.proxy.Player> found = server.getPlayer(UUID.fromString(identity.uuid()));
            if (found.isPresent() && identity.name().equals(found.get().getUsername())) {
                return found;
            }
        } catch (IllegalArgumentException ignored) { }
        return Optional.empty();
    }

    @Override public void logInfo(String message) { logger.info(message); }
    @Override public void logWarn(String message) { logger.warn(message); }
    @Override public void logError(String message) { logger.error(message); }
}
