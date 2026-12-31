package shitbotteam.ultra.minecraft.bukkit;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import shitbotteam.ultra.minecraft.api.CancellationToken;
import shitbotteam.ultra.minecraft.api.IdentityMode;
import shitbotteam.ultra.minecraft.api.PermissionCheckRequest;
import shitbotteam.ultra.minecraft.api.PermissionCheckResult;

/**
 * Checks online permissions directly on the owning entity/main thread (skipping global hops
 * on Folia) and runs all offline lookups (Paper cache / LuckPerms / Vault) asynchronously
 * with cached reflection handles so Mojang or disk I/O never stalls server ticks.
 */
final class BukkitPermissionResolver {
    private final BukkitSchedulerAdapter scheduler;
    private volatile LuckPermsHandle luckPermsCache;
    private volatile VaultHandle vaultCache;

    BukkitPermissionResolver(BukkitSchedulerAdapter scheduler) {
        this.scheduler = scheduler;
    }

    CompletionStage<PermissionCheckResult> check(PermissionCheckRequest req, CancellationToken cancel) {
        CompletableFuture<PermissionCheckResult> result = new CompletableFuture<PermissionCheckResult>();
        String perm = req.effectivePermission();
        if (cancel.isCancelled()) {
            result.complete(new PermissionCheckResult(req.player(), perm, false, "canceled"));
            return result;
        }
        if (BukkitSchedulerAdapter.isFolia()) {
            Player online = BukkitCompat.findPlayerExact(req.player());
            if (online != null) {
                checkOnline(online, req, perm, cancel, result);
            } else {
                scheduler.executeAsync(() -> checkOffline(req, perm, cancel, result));
            }
            return result;
        }
        scheduler.executeGlobal(() -> {
            if (cancel.isCancelled()) {
                result.complete(new PermissionCheckResult(req.player(), perm, false, "canceled"));
                return;
            }
            Player online = BukkitCompat.findPlayerExact(req.player());
            if (online != null) {
                checkOnline(online, req, perm, cancel, result);
                return;
            }
            scheduler.executeAsync(() -> checkOffline(req, perm, cancel, result));
        });
        return result;
    }

    private void checkOnline(Player online, PermissionCheckRequest req, String perm,
                             CancellationToken cancel, CompletableFuture<PermissionCheckResult> result) {
        scheduler.executeForPlayer(online, () -> {
            if (cancel.isCancelled()) {
                result.complete(new PermissionCheckResult(req.player(), perm, false, "canceled"));
                return;
            }
            try {
                boolean allowed = online.isOnline() && online.hasPermission(perm);
                result.complete(new PermissionCheckResult(req.player(), perm, allowed, "bukkit"));
            } catch (Throwable err) {
                result.complete(new PermissionCheckResult(req.player(), perm, false, "error"));
            }
        }, () -> scheduler.executeAsync(() -> checkOffline(req, perm, cancel, result)));
    }

    private void checkOffline(PermissionCheckRequest req, String perm,
                              CancellationToken cancel, CompletableFuture<PermissionCheckResult> result) {
        if (cancel.isCancelled()) {
            result.complete(new PermissionCheckResult(req.player(), perm, false, "canceled"));
            return;
        }
        String name = req.player().name();
        UUID uuid = resolveUuid(req);
        OfflinePlayer offline = resolveOfflinePlayer(name, uuid, req.player().identityMode());
        if (offline != null && name.equals(offline.getName())) {
            try {
                if (offline.isOp()) {
                    result.complete(new PermissionCheckResult(req.player(), perm, true, "op"));
                    return;
                }
            } catch (Throwable ignored) { }
            if (uuid == null) {
                uuid = offline.getUniqueId();
            }
        }
        if (uuid != null) {
            CompletionStage<Boolean> lp = tryLuckPerms(uuid, perm);
            if (lp != null) {
                lp.whenComplete((allowed, err) -> {
                    if (cancel.isCancelled()) {
                        result.complete(new PermissionCheckResult(req.player(), perm, false, "canceled"));
                    } else {
                        result.complete(new PermissionCheckResult(
                                req.player(), perm, err == null && Boolean.TRUE.equals(allowed), "LuckPerms"));
                    }
                });
                return;
            }
        }
        boolean vaultAllowed = offline != null && name.equals(offline.getName()) && tryVault(offline, perm);
        result.complete(new PermissionCheckResult(req.player(), perm, vaultAllowed, vaultAllowed ? "Vault" : "none"));
    }

    private static UUID resolveUuid(PermissionCheckRequest req) {
        if (req.player().identityMode() == IdentityMode.OFFLINE) {
            return UUID.nameUUIDFromBytes(("OfflinePlayer:" + req.player().name()).getBytes(StandardCharsets.UTF_8));
        }
        String raw = req.player().uuid();
        if (raw == null || raw.isEmpty()) return null;
        try { return UUID.fromString(raw); }
        catch (IllegalArgumentException ignored) { return null; }
    }

    @SuppressWarnings("deprecation")
    private static OfflinePlayer resolveOfflinePlayer(String name, UUID uuid, IdentityMode mode) {
        // 1. Prefer Paper/Folia non-blocking cache lookup when available.
        OfflinePlayer cached = BukkitCompat.getOfflinePlayerIfCached(name);
        if (cached != null && name.equals(cached.getName())) {
            return cached;
        }
        // 2. Direct UUID lookup avoids Mojang HTTP requests.
        if (uuid != null) {
            try {
                OfflinePlayer byId = Bukkit.getOfflinePlayer(uuid);
                if (byId != null && (name.equals(byId.getName()) || mode != IdentityMode.OFFLINE)) {
                    return byId;
                }
            } catch (Throwable ignored) { }
        }
        // 3. Last-resort name lookup runs strictly on the async worker thread.
        try {
            return Bukkit.getOfflinePlayer(name);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private CompletionStage<Boolean> tryLuckPerms(UUID uuid, String permission) {
        LuckPermsHandle lp = resolveLuckPerms();
        if (lp == null) return null;
        try {
            Object stage = lp.loadUser.invoke(lp.userManager, uuid);
            if (!(stage instanceof CompletionStage<?>)) return null;
            return ((CompletionStage<?>) stage).thenApply(user -> {
                if (user == null) return Boolean.FALSE;
                try {
                    Method getCachedData = lp.getCachedData;
                    if (getCachedData == null) {
                        getCachedData = user.getClass().getMethod("getCachedData");
                        lp.getCachedData = getCachedData;
                    }
                    Object cached = getCachedData.invoke(user);
                    Method getPermissionData = lp.getPermissionData;
                    if (getPermissionData == null) {
                        getPermissionData = cached.getClass().getMethod("getPermissionData");
                        lp.getPermissionData = getPermissionData;
                    }
                    Object permData = getPermissionData.invoke(cached);
                    Method checkPermission = lp.checkPermission;
                    if (checkPermission == null) {
                        checkPermission = permData.getClass().getMethod("checkPermission", String.class);
                        lp.checkPermission = checkPermission;
                    }
                    Object tristate = checkPermission.invoke(permData, permission);
                    Method asBoolean = lp.asBoolean;
                    if (asBoolean == null) {
                        asBoolean = tristate.getClass().getMethod("asBoolean");
                        lp.asBoolean = asBoolean;
                    }
                    return Boolean.TRUE.equals(asBoolean.invoke(tristate));
                } catch (Throwable ignored) {
                    return Boolean.FALSE;
                }
            });
        } catch (Throwable ignored) {
            return null;
        }
    }

    private LuckPermsHandle resolveLuckPerms() {
        Plugin plugin = Bukkit.getPluginManager().getPlugin("LuckPerms");
        if (plugin == null || !plugin.isEnabled()) {
            luckPermsCache = null;
            return null;
        }
        LuckPermsHandle cached = luckPermsCache;
        if (cached != null && cached.plugin == plugin) {
            return cached;
        }
        try {
            Class<?> provider = Class.forName("net.luckperms.api.LuckPermsProvider", true, plugin.getClass().getClassLoader());
            Object api = provider.getMethod("get").invoke(null);
            Object userManager = api.getClass().getMethod("getUserManager").invoke(api);
            Method loadUser = userManager.getClass().getMethod("loadUser", UUID.class);
            LuckPermsHandle next = new LuckPermsHandle(plugin, userManager, loadUser);
            luckPermsCache = next;
            return next;
        } catch (Throwable ignored) {
            luckPermsCache = null;
            return null;
        }
    }

    private boolean tryVault(OfflinePlayer player, String permission) {
        VaultHandle vault = resolveVault();
        if (vault == null) return false;
        try {
            Object arg = vault.acceptsOffline ? player : player.getName();
            return Boolean.TRUE.equals(vault.playerHas.invoke(vault.provider, (Object) null, arg, permission));
        } catch (Throwable ignored) {
            vaultCache = null;
            return false;
        }
    }

    private VaultHandle resolveVault() {
        Plugin plugin = Bukkit.getPluginManager().getPlugin("Vault");
        if (plugin == null || !plugin.isEnabled()) {
            vaultCache = null;
            return null;
        }
        VaultHandle cached = vaultCache;
        if (cached != null && cached.plugin == plugin) {
            return cached;
        }
        try {
            Class<?> permClass = Class.forName("net.milkbowl.vault.permission.Permission", true, plugin.getClass().getClassLoader());
            Object reg = Bukkit.getServicesManager().getRegistration(permClass);
            if (reg == null) return null;
            Object provider = reg.getClass().getMethod("getProvider").invoke(reg);
            if (provider == null) return null;
            for (Method m : provider.getClass().getMethods()) {
                if (!"playerHas".equals(m.getName()) || m.getParameterTypes().length != 3) continue;
                Class<?> playerType = m.getParameterTypes()[1];
                boolean acceptsOffline = OfflinePlayer.class.isAssignableFrom(playerType);
                VaultHandle next = new VaultHandle(plugin, provider, m, acceptsOffline);
                vaultCache = next;
                return next;
            }
        } catch (Throwable ignored) { }
        vaultCache = null;
        return null;
    }

    private static final class LuckPermsHandle {
        final Plugin plugin;
        final Object userManager;
        final Method loadUser;
        volatile Method getCachedData;
        volatile Method getPermissionData;
        volatile Method checkPermission;
        volatile Method asBoolean;

        LuckPermsHandle(Plugin plugin, Object userManager, Method loadUser) {
            this.plugin = plugin;
            this.userManager = userManager;
            this.loadUser = loadUser;
        }
    }

    private static final class VaultHandle {
        final Plugin plugin;
        final Object provider;
        final Method playerHas;
        final boolean acceptsOffline;

        VaultHandle(Plugin plugin, Object provider, Method playerHas, boolean acceptsOffline) {
            this.plugin = plugin;
            this.provider = provider;
            this.playerHas = playerHas;
            this.acceptsOffline = acceptsOffline;
        }
    }
}
