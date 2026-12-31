package shitbotteam.ultra.minecraft.nukkit;

import cn.nukkit.command.Command;
import cn.nukkit.command.CommandSender;
import cn.nukkit.event.EventHandler;
import cn.nukkit.event.EventPriority;
import cn.nukkit.event.Listener;
import cn.nukkit.event.player.PlayerAsyncPreLoginEvent;
import cn.nukkit.event.player.PlayerChatEvent;
import cn.nukkit.event.player.PlayerJoinEvent;
import cn.nukkit.event.player.PlayerQuitEvent;
import cn.nukkit.inventory.PlayerInventory;
import cn.nukkit.item.Item;
import cn.nukkit.plugin.PluginBase;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import shitbotteam.ultra.minecraft.api.*;
import shitbotteam.ultra.minecraft.common.*;

/** Thin Nukkit-MOT adapter backed by ShitBotUltra-MC-API with off-thread JSON and lifecycle work. */
public final class ShitBotUltraNukkit extends PluginBase implements Listener, HostCallbacks {
    private final AtomicBoolean reloading = new AtomicBoolean();
    private volatile ThreadPoolExecutor asyncPool;
    private volatile BridgeService service;
    private volatile boolean stopping;

    @Override
    public void onEnable() {
        stopping = false;
        getServer().getPluginManager().registerEvents(this, this);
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
        return current == null ? Optional.empty() : current.client();
    }

    @Override
    public void onDisable() {
        stopping = true;
        BridgeService current = this.service;
        this.service = null;
        if (current != null) {
            current.close();
        }
        ThreadPoolExecutor pool = this.asyncPool;
        if (pool != null) {
            pool.shutdownNow();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAsyncPreLogin(PlayerAsyncPreLoginEvent event) {
        if (event.getLoginResult() != PlayerAsyncPreLoginEvent.LoginResult.SUCCESS) return;
        BridgeService current = this.service;
        if (current == null) {
            event.disAllow("ShitBotUltra 正在启动或重载，请稍后重试");
            return;
        }
        if (!current.config().loginGate()) return;
        try {
            long waitMs = Math.min(31_000L, current.config().requestTimeout().toMillis() + 1000L);
            LoginDecision decision = current.authorizeLogin(event.getName(), event.getUuid())
                    .get(waitMs, TimeUnit.MILLISECONDS);
            if (!decision.allowed()) {
                String msg = decision.reason().isEmpty() ? "未通过绑定/白名单校验" : decision.reason();
                if (!decision.code().isEmpty()) {
                    msg = msg + "\n绑定验证码: " + decision.code();
                }
                event.disAllow(msg);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            if (current.config().failClosed()) {
                event.disAllow("Core 登录校验中断，请稍后重试");
            }
        } catch (Exception unavailable) {
            if (current.config().failClosed()) {
                event.disAllow("Core 暂不可用，请稍后重试");
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        BridgeService current = this.service;
        if (current == null) return;
        cn.nukkit.Player player = event.getPlayer();
        current.playerJoined(player.getName(), player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        BridgeService current = this.service;
        if (current == null) return;
        cn.nukkit.Player player = event.getPlayer();
        String name = player.getName();
        UUID uuid = player.getUniqueId();
        current.playerLeft(name, uuid);
        if (current.config().inventoryReadEnabled() && current.isReady()) {
            try {
                Player id = current.makePlayer(name, uuid);
                RawInventoryData raw = captureRawInventory(player);
                runAsync(() -> {
                    try {
                        current.reportInventorySnapshot(serializeInventory(id, raw));
                    } catch (Throwable ignored) { }
                });
            } catch (Throwable ignored) { }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(PlayerChatEvent event) {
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
            runAsync(() -> {
                try {
                    startOrReload();
                    String msg = CommandText.reloaded(this.service);
                    runPrimary(() -> sender.sendMessage(msg));
                } catch (Throwable err) {
                    String msg = CommandText.reloadFailed(err.getMessage());
                    runPrimary(() -> sender.sendMessage(msg));
                } finally {
                    reloading.set(false);
                }
            });
            return true;
        }
        sender.sendMessage(CommandText.usage());
        return true;
    }

    @Override public String platformName() { return "nukkit-mot"; }
    @Override public String pluginVersion() { return getDescription().getVersion(); }

    @Override
    public String minecraftVersion() {
        String ver = getServer().getVersion();
        return ver == null || ver.trim().isEmpty() ? "unknown" : TextFormat.singleLine(ver, 64);
    }

    @Override
    public boolean supportsCapability(String capability) {
        return Capabilities.CHAT_SEND.equals(capability)
                || Capabilities.PLAYER_KICK.equals(capability)
                || Capabilities.COMMAND_EXECUTE.equals(capability)
                || Capabilities.INVENTORY_READ.equals(capability)
                || Capabilities.TPS_READ.equals(capability)
                || Capabilities.PERMISSION_CHECK.equals(capability);
    }

    @Override
    public void captureSnapshot(SnapshotSink sink) {
        runPrimary(() -> {
            if (sink.isCancelled() || stopping) return;
            BridgeService current = this.service;
            if (current == null || !current.config().sessionAuthority()) {
                sink.fail();
                return;
            }
            try {
                Collection<cn.nukkit.Player> onlineList = getServer().getOnlinePlayers().values();
                List<Player> players = new ArrayList<>(onlineList.size());
                for (cn.nukkit.Player online : onlineList) {
                    if (online != null && online.isOnline()) {
                        players.add(current.makePlayer(online.getName(), online.getUniqueId()));
                    }
                }
                sink.submit(players);
            } catch (Throwable err) {
                sink.fail();
            }
        });
    }

    @Override
    public CompletionStage<Void> broadcast(GameBroadcast message, CancellationToken cancellation) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        runPrimary(() -> {
            if (cancellation.isCancelled() || stopping) {
                future.completeExceptionally(new ActionRejectedException("CANCELED"));
                return;
            }
            getServer().broadcastMessage(message.text());
            future.complete(null);
        });
        return future;
    }

    @Override
    public CompletionStage<Void> kick(GameKick kick, CancellationToken cancellation) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        runPrimary(() -> {
            if (cancellation.isCancelled() || stopping) {
                future.completeExceptionally(new ActionRejectedException("CANCELED"));
                return;
            }
            cn.nukkit.Player target = findPlayer(kick.player());
            if (target == null) {
                future.completeExceptionally(new ActionRejectedException("NOT_FOUND", "Player is not online"));
                return;
            }
            target.kick(kick.reason(), false);
            future.complete(null);
        });
        return future;
    }

    @Override
    public CompletionStage<Void> executeCommand(GameCommand command, CancellationToken cancellation) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        runPrimary(() -> {
            if (cancellation.isCancelled() || stopping) {
                future.completeExceptionally(new ActionRejectedException("CANCELED"));
                return;
            }
            try {
                boolean ok = getServer().dispatchCommand(getServer().getConsoleSender(), command.command());
                if (!ok) {
                    future.completeExceptionally(new IllegalStateException("Nukkit command was not confirmed"));
                    return;
                }
                future.complete(null);
            } catch (Throwable err) {
                future.completeExceptionally(err);
            }
        });
        return future;
    }

    @Override
    public CompletionStage<InventorySnapshot> readInventory(Player player, CancellationToken cancellation) {
        CompletableFuture<InventorySnapshot> future = new CompletableFuture<>();
        runPrimary(() -> {
            if (cancellation.isCancelled() || stopping) {
                future.completeExceptionally(new ActionRejectedException("CANCELED"));
                return;
            }
            cn.nukkit.Player target = findPlayer(player);
            if (target == null || !target.isOnline()) {
                future.completeExceptionally(new ActionRejectedException("NOT_FOUND", "Player is not online"));
                return;
            }
            RawInventoryData raw;
            try {
                raw = captureRawInventory(target);
            } catch (Throwable err) {
                future.completeExceptionally(err);
                return;
            }
            runAsync(() -> {
                if (cancellation.isCancelled() || stopping) {
                    future.completeExceptionally(new ActionRejectedException("CANCELED"));
                    return;
                }
                try {
                    future.complete(serializeInventory(player, raw));
                } catch (Throwable err) {
                    future.completeExceptionally(err);
                }
            });
        });
        return future;
    }

    @Override
    public CompletionStage<ServerPerformance> readPerformance(CancellationToken cancellation) {
        float avgTps = getServer().getTicksPerSecondAverage();
        Double tps = Float.isFinite(avgTps) && avgTps >= 0f
                ? Double.valueOf(Math.round(Math.min(20.0, avgTps) * 100.0) / 100.0)
                : null;
        ServerPerformance perf = JvmTelemetry.populateSystem(ServerPerformance.builder())
                .tps(tps)
                .onlinePlayers(getServer().getOnlinePlayersCount())
                .maxPlayers(Math.max(0, getServer().getMaxPlayers()))
                .build();
        return CompletableFuture.completedFuture(perf);
    }

    @Override
    public CompletionStage<PermissionCheckResult> checkPermission(PermissionCheckRequest request, CancellationToken cancellation) {
        CompletableFuture<PermissionCheckResult> future = new CompletableFuture<>();
        runPrimary(() -> {
            if (cancellation.isCancelled() || stopping) {
                future.completeExceptionally(new ActionRejectedException("CANCELED"));
                return;
            }
            String perm = request.effectivePermission();
            cn.nukkit.Player target = findPlayer(request.player());
            if (target != null && target.isOnline()) {
                future.complete(new PermissionCheckResult(request.player(), perm, target.hasPermission(perm), "nukkit"));
            } else {
                future.complete(new PermissionCheckResult(request.player(), perm, false, "offline"));
            }
        });
        return future;
    }

    private static RawInventoryData captureRawInventory(cn.nukkit.Player player) {
        PlayerInventory inv = player.getInventory();
        List<RawItem> items = new ArrayList<>();
        for (int slot = 0; slot < 36; slot++) {
            RawItem item = readItem(slot, inv.getItem(slot));
            if (item != null) items.add(item);
        }
        Item[] armorContents = inv.getArmorContents();
        List<RawItem> armor = new ArrayList<>(armorContents == null ? 0 : armorContents.length);
        if (armorContents != null) {
            for (int i = 0; i < armorContents.length; i++) {
                RawItem item = readItem(100 + i, armorContents[i]);
                if (item != null) armor.add(item);
            }
        }
        RawItem offhand = null;
        if (player.getOffhandInventory() != null) {
            offhand = readItem(40, player.getOffhandInventory().getItem(0));
        }
        return new RawInventoryData(
                items,
                armor,
                offhand,
                player.getHealth(),
                player.getFoodData() == null ? 0 : player.getFoodData().getLevel(),
                player.getExperienceLevel());
    }

    private static RawItem readItem(int slot, Item item) {
        if (item == null || item.isNull() || item.getCount() <= 0) return null;
        String id;
        try { id = item.getNamespaceId(); }
        catch (Throwable ignored) { id = "minecraft:item_" + Math.max(0, item.getId()); }
        if (id == null || id.trim().isEmpty()) {
            id = "minecraft:item_" + Math.max(0, item.getId());
        }
        String name = item.getName() == null ? id : item.getName();
        String customName = item.hasCustomName() ? item.getCustomName() : null;
        return new RawItem(slot, id, name, item.getCount(), item.getDamage(), item.hasEnchantments(), customName);
    }

    private static InventorySnapshot serializeInventory(Player identity, RawInventoryData raw) {
        JsonObject root = new JsonObject();

        JsonArray items = new JsonArray();
        for (int i = 0; i < raw.items.size(); i++) {
            items.add(toJson(raw.items.get(i)));
        }
        root.add("items", items);

        JsonArray armor = new JsonArray();
        for (int i = 0; i < raw.armor.size(); i++) {
            armor.add(toJson(raw.armor.get(i)));
        }
        root.add("armor", armor);

        JsonArray offhand = new JsonArray();
        if (raw.offhand != null) {
            offhand.add(toJson(raw.offhand));
        }
        root.add("offhand", offhand);

        root.addProperty("health", raw.health);
        root.addProperty("food", raw.food);
        root.addProperty("level", raw.level);
        return InventorySnapshot.capture(identity, JsonData.of(root.toString()));
    }

    private static JsonObject toJson(RawItem item) {
        JsonObject obj = new JsonObject();
        obj.addProperty("slot", item.slot);
        obj.addProperty("id", item.id);
        obj.addProperty("name", item.name);
        obj.addProperty("count", item.count);
        if (item.damage > 0) obj.addProperty("damage", item.damage);
        if (item.enchanted) obj.addProperty("enchanted", true);
        if (item.customName != null) {
            String clean = TextFormat.stripLegacyColors(item.customName);
            if (!clean.isEmpty()) obj.addProperty("display_name", clean);
        }
        return obj;
    }

    private cn.nukkit.Player findPlayer(Player identity) {
        if (identity.identityMode() == IdentityMode.OFFLINE) {
            cn.nukkit.Player direct = getServer().getPlayerExact(identity.name());
            if (direct != null && identity.name().equals(direct.getName())) {
                return direct;
            }
            for (cn.nukkit.Player online : getServer().getOnlinePlayers().values()) {
                if (online != null && identity.name().equals(online.getName())) return online;
            }
            return null;
        }
        try {
            Optional<cn.nukkit.Player> found = getServer().getPlayer(UUID.fromString(identity.uuid()));
            if (found.isPresent() && identity.name().equals(found.get().getName())) {
                return found.get();
            }
        } catch (IllegalArgumentException ignored) { }
        return null;
    }

    private void runAsync(Runnable task) {
        if (stopping) return;
        ThreadPoolExecutor pool = this.asyncPool;
        if (pool == null) {
            synchronized (this) {
                if (stopping) return;
                if (this.asyncPool == null) {
                    AtomicInteger seq = new AtomicInteger();
                    ThreadPoolExecutor created = new ThreadPoolExecutor(
                            2, 2, 60L, TimeUnit.SECONDS,
                            new LinkedBlockingQueue<>(),
                            r -> {
                                Thread t = new Thread(r, "sbu-nukkit-async-" + seq.incrementAndGet());
                                t.setDaemon(true);
                                return t;
                            });
                    created.allowCoreThreadTimeOut(true);
                    this.asyncPool = created;
                }
                pool = this.asyncPool;
            }
        }
        try {
            pool.execute(() -> {
                if (stopping) return;
                try { task.run(); }
                catch (Throwable err) { logWarn("Async task failed: " + err.getMessage()); }
            });
        } catch (RuntimeException ignored) {
            // Shutting down.
        }
    }

    private void runPrimary(Runnable task) {
        if (getServer().isPrimaryThread()) {
            task.run();
        } else {
            getServer().getScheduler().scheduleTask(this, task);
        }
    }

    private static final class RawItem {
        final int slot;
        final String id;
        final String name;
        final int count;
        final int damage;
        final boolean enchanted;
        final String customName;

        RawItem(int slot, String id, String name, int count, int damage, boolean enchanted, String customName) {
            this.slot = slot;
            this.id = id;
            this.name = name;
            this.count = count;
            this.damage = damage;
            this.enchanted = enchanted;
            this.customName = customName;
        }
    }

    private static final class RawInventoryData {
        final List<RawItem> items;
        final List<RawItem> armor;
        final RawItem offhand;
        final float health;
        final int food;
        final int level;

        RawInventoryData(List<RawItem> items, List<RawItem> armor, RawItem offhand,
                         float health, int food, int level) {
            this.items = items;
            this.armor = armor;
            this.offhand = offhand;
            this.health = health;
            this.food = food;
            this.level = level;
        }
    }

    @Override public void logInfo(String message) { getLogger().info(message); }
    @Override public void logWarn(String message) { getLogger().warning(message); }
    @Override public void logError(String message) { getLogger().error(message); }
}
