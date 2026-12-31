package shitbotteam.ultra.minecraft.bukkit;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import shitbotteam.ultra.minecraft.api.*;
import shitbotteam.ultra.minecraft.bukkit.auth.AuthMeHook;
import shitbotteam.ultra.minecraft.common.*;

/** Unified Bukkit / Spigot / Paper / Folia plugin entry (1.7.10-26.4). */
public final class ShitBotUltraBukkit extends JavaPlugin implements Listener, HostCallbacks {
    private BukkitSchedulerAdapter scheduler;
    private BukkitTpsMonitor tpsMonitor;
    private BukkitPermissionResolver permissionResolver;
    private BukkitPlaceholderResolver placeholderResolver;
    private AuthMeHook authMeHook;
    private final AtomicBoolean reloading = new AtomicBoolean();
    private volatile BridgeService service;
    private volatile boolean stopping;

    @Override
    public void onEnable() {
        stopping = false;
        scheduler = new BukkitSchedulerAdapter(this);
        tpsMonitor = new BukkitTpsMonitor(scheduler);
        permissionResolver = new BukkitPermissionResolver(scheduler);
        placeholderResolver = new BukkitPlaceholderResolver(scheduler);
        authMeHook = new AuthMeHook();
        tpsMonitor.start();

        Bukkit.getPluginManager().registerEvents(this, this);
        startOrReload();
    }

    private synchronized void startOrReload() {
        BridgeService previous = this.service;
        this.service = null;
        if (previous != null) {
            previous.close();
        }
        try {
            Path configFile = SimpleYamlConfig.ensureDefaultConfig(getDataFolder().toPath(), getClassLoader());
            BridgeConfig cfg = SimpleYamlConfig.load(configFile);
            if ("authme".equals(cfg.authProvider()) && authMeHook.isPluginPresent() && !authMeHook.isAvailable()) {
                logInfo("检测到已安装 AuthMe，AuthMeHook 框架已就绪，待接入 AuthMeApi 后即可开启 password.reset / password.change。");
            }
            BridgeService next = new BridgeService(cfg, this);
            this.service = next;
            next.start();
        } catch (Throwable err) {
            logError("加载 ShitBotUltra 配置失败: " + err.getMessage());
        }
    }

    /** Public accessor for addons/AuthMe integrations reusing the single managed client. */
    public Optional<BridgeClient> bridgeClient() {
        BridgeService current = this.service;
        return current == null ? Optional.<BridgeClient>empty() : current.client();
    }

    @Override
    public void onDisable() {
        stopping = true;
        if (tpsMonitor != null) {
            tpsMonitor.stop();
        }
        BridgeService current = this.service;
        this.service = null;
        if (current != null) {
            current.close();
        }
        if (scheduler != null) {
            scheduler.shutdown();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        BridgeService current = this.service;
        if (current == null) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, "ShitBotUltra 正在启动或重载，请稍后重试");
            return;
        }
        if (!current.config().loginGate()) return;
        if (!event.isAsynchronous()) {
            if (current.config().failClosed()) {
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, "无法在游戏主线程等待 Core 登录校验");
            }
            return;
        }
        try {
            long waitMs = Math.min(31_000L, current.config().requestTimeout().toMillis() + 1000L);
            LoginDecision decision = current.authorizeLogin(event.getName(), event.getUniqueId())
                    .get(waitMs, TimeUnit.MILLISECONDS);
            if (!decision.allowed()) {
                String msg = decision.reason().isEmpty() ? "未通过绑定/白名单校验" : decision.reason();
                if (!decision.code().isEmpty()) {
                    msg = msg + "\n绑定验证码: " + decision.code();
                }
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_WHITELIST, msg);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            if (current.config().failClosed()) {
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, "Core 登录校验中断，请稍后重试");
            }
        } catch (Exception unavailable) {
            if (current.config().failClosed()) {
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, "Core 暂不可用，请稍后重试");
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        BridgeService current = this.service;
        if (current == null) return;
        org.bukkit.entity.Player player = event.getPlayer();
        current.playerJoined(player.getName(), player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        BridgeService current = this.service;
        if (current == null) return;
        org.bukkit.entity.Player player = event.getPlayer();
        final String name = player.getName();
        final UUID uuid = player.getUniqueId();
        current.playerLeft(name, uuid);
        if (current.config().inventoryReadEnabled() && current.isReady()) {
            try {
                final Player id = current.makePlayer(name, uuid);
                final BukkitInventoryReader.RawInventoryData raw = BukkitInventoryReader.captureRaw(player);
                scheduler.executeAsync(() -> {
                    try {
                        current.reportInventorySnapshot(BukkitInventoryReader.serialize(id, raw));
                    } catch (Throwable ignored) {
                        // Best-effort quit inventory snapshot.
                    }
                });
            } catch (Throwable ignored) {
                // Best-effort quit inventory snapshot.
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent event) {
        BridgeService current = this.service;
        if (current == null) return;
        current.playerChat(event.getPlayer().getName(), event.getPlayer().getUniqueId(), event.getMessage());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(CommandText.ADMIN_PERMISSION)) {
            sender.sendMessage(CommandText.noPermission());
            return true;
        }
        if (args.length == 0 || "status".equalsIgnoreCase(args[0])) {
            sender.sendMessage(CommandText.statusLine(this.service));
            return true;
        }
        if ("reload".equalsIgnoreCase(args[0])) {
            if (!reloading.compareAndSet(false, true)) {
                sender.sendMessage(CommandText.reloading());
                return true;
            }
            sender.sendMessage(CommandText.reloading());
            scheduler.executeAsync(() -> {
                try {
                    startOrReload();
                    scheduler.sendMessage(sender, CommandText.reloaded(this.service));
                } catch (Throwable err) {
                    scheduler.sendMessage(sender, CommandText.reloadFailed(err.getMessage()));
                } finally {
                    reloading.set(false);
                }
            });
            return true;
        }
        sender.sendMessage(CommandText.usage());
        return true;
    }

    @Override public String platformName() { return BukkitCompat.detectPlatformName(); }
    @Override public String pluginVersion() { return getDescription().getVersion(); }
    @Override public String minecraftVersion() { return BukkitCompat.detectMinecraftVersion(); }

    @Override
    public boolean supportsCapability(String capability) {
        if (Capabilities.PLACEHOLDER_RESOLVE.equals(capability)) {
            return BukkitPlaceholderResolver.isInstalled();
        }
        return Capabilities.ALL.contains(capability);
    }

    @Override
    public void captureSnapshot(SnapshotSink sink) {
        Runnable task = () -> {
            if (sink.isCancelled() || stopping) return;
            BridgeService current = this.service;
            if (current == null || !current.config().sessionAuthority()) {
                sink.fail();
                return;
            }
            try {
                List<org.bukkit.entity.Player> onlineList = BukkitCompat.onlinePlayers();
                List<Player> players = new ArrayList<Player>(onlineList.size());
                for (org.bukkit.entity.Player online : onlineList) {
                    players.add(current.makePlayer(online.getName(), online.getUniqueId()));
                }
                sink.submit(players);
            } catch (Throwable err) {
                sink.fail();
            }
        };
        if (BukkitSchedulerAdapter.isFolia()) {
            // Folia's online player registry is concurrent; avoid global-region tick contention.
            scheduler.executeAsync(task);
        } else {
            scheduler.executeGlobal(task);
        }
    }

    @Override
    public CompletionStage<Void> broadcast(GameBroadcast message, CancellationToken cancellation) {
        return globalTask(cancellation, () -> {
            Bukkit.broadcastMessage(message.text());
            return null;
        });
    }

    @Override
    public CompletionStage<Void> kick(GameKick kick, CancellationToken cancellation) {
        CompletableFuture<Void> future = new CompletableFuture<Void>();
        if (cancellation.isCancelled() || stopping) {
            future.completeExceptionally(new ActionRejectedException("CANCELED"));
            return future;
        }
        if (BukkitSchedulerAdapter.isFolia()) {
            kickResolved(kick, cancellation, future);
            return future;
        }
        try {
            scheduler.executeGlobal(() -> kickResolved(kick, cancellation, future));
        } catch (RuntimeException notScheduled) {
            future.completeExceptionally(new ActionRejectedException("CANCELED"));
        }
        return future;
    }

    private void kickResolved(GameKick kick, CancellationToken cancellation, CompletableFuture<Void> future) {
        if (cancellation.isCancelled() || stopping) {
            future.completeExceptionally(new ActionRejectedException("CANCELED"));
            return;
        }
        org.bukkit.entity.Player target = BukkitCompat.findPlayerExact(kick.player());
        if (target == null) {
            future.completeExceptionally(new ActionRejectedException("NOT_FOUND", "Player is not online"));
            return;
        }
        scheduler.executeForPlayer(target, () -> {
            if (cancellation.isCancelled() || stopping) {
                future.completeExceptionally(new ActionRejectedException("CANCELED"));
                return;
            }
            try {
                target.kickPlayer(kick.reason());
                future.complete(null);
            } catch (Throwable err) {
                future.completeExceptionally(err);
            }
        }, () -> future.completeExceptionally(new ActionRejectedException("NOT_FOUND", "Player disconnected")));
    }

    @Override
    public CompletionStage<Void> executeCommand(GameCommand command, CancellationToken cancellation) {
        return globalTask(cancellation, () -> {
            if (!Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command.command())) {
                throw new IllegalStateException("Console command was not confirmed");
            }
            return null;
        });
    }

    @Override
    public CompletionStage<InventorySnapshot> readInventory(Player player, CancellationToken cancellation) {
        CompletableFuture<InventorySnapshot> future = new CompletableFuture<InventorySnapshot>();
        if (cancellation.isCancelled() || stopping) {
            future.completeExceptionally(new ActionRejectedException("CANCELED"));
            return future;
        }
        if (BukkitSchedulerAdapter.isFolia()) {
            readInventoryResolved(player, cancellation, future);
            return future;
        }
        try {
            scheduler.executeGlobal(() -> readInventoryResolved(player, cancellation, future));
        } catch (RuntimeException notScheduled) {
            future.completeExceptionally(new ActionRejectedException("CANCELED"));
        }
        return future;
    }

    private void readInventoryResolved(Player player, CancellationToken cancellation,
                                       CompletableFuture<InventorySnapshot> future) {
        if (cancellation.isCancelled() || stopping) {
            future.completeExceptionally(new ActionRejectedException("CANCELED"));
            return;
        }
        org.bukkit.entity.Player target = BukkitCompat.findPlayerExact(player);
        if (target == null || !target.isOnline()) {
            future.completeExceptionally(new ActionRejectedException("NOT_FOUND", "Player is not online"));
            return;
        }
        scheduler.executeForPlayer(target, () -> {
            if (cancellation.isCancelled() || stopping) {
                future.completeExceptionally(new ActionRejectedException("CANCELED"));
                return;
            }
            final BukkitInventoryReader.RawInventoryData raw;
            try {
                raw = BukkitInventoryReader.captureRaw(target);
            } catch (Throwable err) {
                future.completeExceptionally(err);
                return;
            }
            scheduler.executeAsync(() -> {
                if (cancellation.isCancelled() || stopping) {
                    future.completeExceptionally(new ActionRejectedException("CANCELED"));
                    return;
                }
                try {
                    future.complete(BukkitInventoryReader.serialize(player, raw));
                } catch (Throwable err) {
                    future.completeExceptionally(err);
                }
            });
        }, () -> future.completeExceptionally(new ActionRejectedException("NOT_FOUND", "Player disconnected")));
    }

    @Override
    public CompletionStage<ServerPerformance> readPerformance(CancellationToken cancellation) {
        return CompletableFuture.completedFuture(tpsMonitor.sample());
    }

    @Override
    public CompletionStage<PermissionCheckResult> checkPermission(PermissionCheckRequest request, CancellationToken cancellation) {
        return permissionResolver.check(request, cancellation);
    }

    @Override
    public CompletionStage<PlaceholderResolveResult> resolvePlaceholder(PlaceholderResolveRequest request, CancellationToken cancellation) {
        return placeholderResolver.resolve(request, cancellation);
    }

    @Override
    public AuthProvider authProvider() {
        BridgeService current = this.service;
        if (current != null && "none".equals(current.config().authProvider())) {
            return null;
        }
        return authMeHook;
    }

    private <T> CompletionStage<T> globalTask(CancellationToken cancellation, Supplier<T> work) {
        CompletableFuture<T> result = new CompletableFuture<T>();
        try {
            scheduler.executeGlobal(() -> {
                if (cancellation.isCancelled() || stopping || !isEnabled()) {
                    result.completeExceptionally(new ActionRejectedException("CANCELED"));
                    return;
                }
                try { result.complete(work.get()); }
                catch (Throwable failure) { result.completeExceptionally(failure); }
            });
        } catch (RuntimeException notScheduled) {
            result.completeExceptionally(new ActionRejectedException("CANCELED"));
        }
        return result;
    }

    @Override public void logInfo(String message) { getLogger().info(message); }
    @Override public void logWarn(String message) { getLogger().warning(message); }
    @Override public void logError(String message) { getLogger().log(Level.SEVERE, message); }
}
