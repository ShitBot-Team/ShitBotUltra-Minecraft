package shitbotteam.ultra.minecraft.bungee;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import net.md_5.bungee.api.CommandSender;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.event.ChatEvent;
import net.md_5.bungee.api.event.LoginEvent;
import net.md_5.bungee.api.event.PlayerDisconnectEvent;
import net.md_5.bungee.api.event.PostLoginEvent;
import net.md_5.bungee.api.plugin.Command;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.api.plugin.Plugin;
import net.md_5.bungee.event.EventHandler;
import net.md_5.bungee.event.EventPriority;
import shitbotteam.ultra.minecraft.api.*;
import shitbotteam.ultra.minecraft.common.*;

/** Thin BungeeCord / Waterfall proxy adapter backed by ShitBotUltra-MC-API. */
public final class ShitBotUltraBungee extends Plugin implements Listener, HostCallbacks {
    private final AtomicBoolean reloading = new AtomicBoolean();
    private volatile BridgeService service;
    private volatile boolean stopping;

    @Override
    public void onEnable() {
        stopping = false;
        getProxy().getPluginManager().registerListener(this, this);
        getProxy().getPluginManager().registerCommand(this, new SbuCommand());
        startOrReload();
    }

    private synchronized void startOrReload() {
        BridgeService previous = this.service;
        this.service = null;
        if (previous != null) {
            previous.close();
        }
        try {
            Path configFile = SimpleYamlConfig.ensureDefaultConfig(getDataFolder().toPath(), getClass().getClassLoader());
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
        return current == null ? Optional.<BridgeClient>empty() : current.client();
    }

    @Override
    public void onDisable() {
        stopping = true;
        BridgeService current = this.service;
        this.service = null;
        if (current != null) {
            current.close();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLogin(LoginEvent event) {
        if (event.isCancelled()) return;
        BridgeService current = this.service;
        if (current == null) {
            event.setCancelled(true);
            event.setCancelReason(TextComponent.fromLegacyText("ShitBotUltra 正在启动或重载，请稍后重试"));
            return;
        }
        if (!current.config().loginGate()) return;
        event.registerIntent(this);
        current.authorizeLogin(event.getConnection().getName(), event.getConnection().getUniqueId())
                .whenComplete((decision, err) -> {
                    try {
                        if (err != null || decision == null || !decision.allowed()) {
                            String msg = decision == null
                                    ? "Core 暂不可用，请稍后重试"
                                    : (decision.reason().isEmpty() ? "未通过绑定/白名单校验" : decision.reason());
                            if (decision != null && !decision.code().isEmpty()) {
                                msg = msg + "\n绑定验证码: " + decision.code();
                            }
                            event.setCancelled(true);
                            event.setCancelReason(TextComponent.fromLegacyText(msg));
                        }
                    } finally {
                        event.completeIntent(this);
                    }
                });
    }

    @EventHandler
    public void onPostLogin(PostLoginEvent event) {
        BridgeService current = this.service;
        if (current == null) return;
        current.playerJoined(event.getPlayer().getName(), event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDisconnect(PlayerDisconnectEvent event) {
        BridgeService current = this.service;
        if (current == null) return;
        current.playerLeft(event.getPlayer().getName(), event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onChat(ChatEvent event) {
        if (event.isCancelled() || event.isCommand() || !(event.getSender() instanceof ProxiedPlayer)) return;
        BridgeService current = this.service;
        if (current == null) return;
        ProxiedPlayer player = (ProxiedPlayer) event.getSender();
        current.playerChat(player.getName(), player.getUniqueId(), event.getMessage());
    }

    private final class SbuCommand extends Command {
        SbuCommand() {
            super("sbu", CommandText.ADMIN_PERMISSION, "shitbotultra");
        }

        @Override
        public void execute(CommandSender sender, String[] args) {
            if (!sender.hasPermission(CommandText.ADMIN_PERMISSION)) {
                sender.sendMessage(TextComponent.fromLegacyText(CommandText.noPermission()));
                return;
            }
            if (args.length == 0 || "status".equalsIgnoreCase(args[0])) {
                sender.sendMessage(TextComponent.fromLegacyText(CommandText.statusLine(service)));
                return;
            }
            if ("reload".equalsIgnoreCase(args[0])) {
                if (!reloading.compareAndSet(false, true)) {
                    sender.sendMessage(TextComponent.fromLegacyText(CommandText.reloading()));
                    return;
                }
                sender.sendMessage(TextComponent.fromLegacyText(CommandText.reloading()));
                getProxy().getScheduler().runAsync(ShitBotUltraBungee.this, () -> {
                    try {
                        startOrReload();
                        sender.sendMessage(TextComponent.fromLegacyText(CommandText.reloaded(service)));
                    } catch (Throwable err) {
                        sender.sendMessage(TextComponent.fromLegacyText(CommandText.reloadFailed(err.getMessage())));
                    } finally {
                        reloading.set(false);
                    }
                });
                return;
            }
            sender.sendMessage(TextComponent.fromLegacyText(CommandText.usage()));
        }
    }

    @Override public String platformName() { return "bungee"; }
    @Override public String pluginVersion() { return getDescription().getVersion(); }

    @Override
    public String minecraftVersion() {
        String ver = getProxy().getGameVersion();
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
        getProxy().getScheduler().runAsync(this, () -> {
            if (sink.isCancelled() || stopping) return;
            BridgeService current = this.service;
            if (current == null || !current.config().sessionAuthority()) {
                sink.fail();
                return;
            }
            try {
                Collection<ProxiedPlayer> onlinePlayers = getProxy().getPlayers();
                List<Player> players = new ArrayList<Player>(onlinePlayers.size());
                for (ProxiedPlayer online : onlinePlayers) {
                    players.add(current.makePlayer(online.getName(), online.getUniqueId()));
                }
                sink.submit(players);
            } catch (Throwable err) {
                sink.fail();
            }
        });
    }

    @Override
    public CompletionStage<Void> broadcast(GameBroadcast message, CancellationToken cancellation) {
        if (cancellation.isCancelled() || stopping) {
            return HostCallbacks.rejected("CANCELED", "Canceled before broadcast");
        }
        getProxy().broadcast(TextComponent.fromLegacyText(message.text()));
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletionStage<Void> kick(GameKick kick, CancellationToken cancellation) {
        if (cancellation.isCancelled() || stopping) {
            return HostCallbacks.rejected("CANCELED", "Canceled before kick");
        }
        ProxiedPlayer target = findPlayer(kick.player());
        if (target == null) {
            return HostCallbacks.rejected("NOT_FOUND", "Player is not online");
        }
        target.disconnect(TextComponent.fromLegacyText(kick.reason()));
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletionStage<Void> executeCommand(GameCommand command, CancellationToken cancellation) {
        if (cancellation.isCancelled() || stopping) {
            return HostCallbacks.rejected("CANCELED", "Canceled before command");
        }
        CompletableFuture<Void> result = new CompletableFuture<Void>();
        getProxy().getScheduler().runAsync(this, () -> {
            if (cancellation.isCancelled() || stopping) {
                result.completeExceptionally(new ActionRejectedException("CANCELED"));
                return;
            }
            try {
                if (!getProxy().getPluginManager().dispatchCommand(getProxy().getConsole(), command.command())) {
                    result.completeExceptionally(new IllegalStateException("BungeeCord command was not confirmed"));
                    return;
                }
                result.complete(null);
            } catch (Throwable err) {
                result.completeExceptionally(err);
            }
        });
        return result;
    }

    @Override
    public CompletionStage<ServerPerformance> readPerformance(CancellationToken cancellation) {
        ProxyServer proxy = getProxy();
        int max = proxy.getConfig() == null ? 0 : Math.max(0, proxy.getConfig().getPlayerLimit());
        ServerPerformance perf = JvmTelemetry.populateSystem(ServerPerformance.builder())
                .tps(null)
                .onlinePlayers(proxy.getOnlineCount())
                .maxPlayers(max)
                .build();
        return CompletableFuture.completedFuture(perf);
    }

    @Override
    public CompletionStage<PermissionCheckResult> checkPermission(PermissionCheckRequest request, CancellationToken cancellation) {
        if (cancellation.isCancelled() || stopping) {
            return HostCallbacks.rejected("CANCELED", "Canceled");
        }
        String perm = request.effectivePermission();
        ProxiedPlayer target = findPlayer(request.player());
        if (target != null) {
            return CompletableFuture.completedFuture(new PermissionCheckResult(request.player(), perm, target.hasPermission(perm), "bungee"));
        }
        return CompletableFuture.completedFuture(new PermissionCheckResult(request.player(), perm, false, "offline"));
    }

    private ProxiedPlayer findPlayer(Player identity) {
        if (identity.identityMode() == IdentityMode.OFFLINE) {
            ProxiedPlayer direct = getProxy().getPlayer(identity.name());
            if (direct != null && identity.name().equals(direct.getName())) {
                return direct;
            }
            for (ProxiedPlayer online : getProxy().getPlayers()) {
                if (identity.name().equals(online.getName())) return online;
            }
            return null;
        }
        try {
            ProxiedPlayer found = getProxy().getPlayer(UUID.fromString(identity.uuid()));
            return found != null && identity.name().equals(found.getName()) ? found : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    @Override public void logInfo(String message) { getLogger().info(message); }
    @Override public void logWarn(String message) { getLogger().warning(message); }
    @Override public void logError(String message) { getLogger().severe(message); }
}
