package shitbotteam.ultra.minecraft.bukkit;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import shitbotteam.ultra.minecraft.api.ActionRejectedException;
import shitbotteam.ultra.minecraft.api.CancellationToken;
import shitbotteam.ultra.minecraft.api.PlaceholderResolveRequest;
import shitbotteam.ultra.minecraft.api.PlaceholderResolveResult;

/**
 * Reflective PlaceholderAPI bridge caching method lookups and executing directly on the
 * player's owning thread (skipping global hops on Folia).
 */
final class BukkitPlaceholderResolver {
    private final BukkitSchedulerAdapter scheduler;
    private volatile PapiHandle cache;

    BukkitPlaceholderResolver(BukkitSchedulerAdapter scheduler) {
        this.scheduler = scheduler;
    }

    static boolean isInstalled() {
        Plugin papi = Bukkit.getPluginManager().getPlugin("PlaceholderAPI");
        return papi != null && papi.isEnabled();
    }

    CompletionStage<PlaceholderResolveResult> resolve(PlaceholderResolveRequest req, CancellationToken cancel) {
        CompletableFuture<PlaceholderResolveResult> result = new CompletableFuture<PlaceholderResolveResult>();
        if (cancel.isCancelled()) {
            result.completeExceptionally(new ActionRejectedException("CANCELED"));
            return result;
        }
        if (BukkitSchedulerAdapter.isFolia()) {
            resolveWithLookup(req, cancel, result);
            return result;
        }
        scheduler.executeGlobal(() -> resolveWithLookup(req, cancel, result));
        return result;
    }

    private void resolveWithLookup(PlaceholderResolveRequest req, CancellationToken cancel,
                                   CompletableFuture<PlaceholderResolveResult> result) {
        if (cancel.isCancelled()) {
            result.completeExceptionally(new ActionRejectedException("CANCELED"));
            return;
        }
        Player player = BukkitCompat.findPlayerExact(req.player());
        if (player == null || !player.isOnline()) {
            result.completeExceptionally(new ActionRejectedException("NOT_FOUND", "Player is not online"));
            return;
        }
        PapiHandle handle = resolveHandle(player);
        if (handle == null) {
            result.completeExceptionally(new ActionRejectedException("UNSUPPORTED_CAPABILITY", "PlaceholderAPI is not enabled"));
            return;
        }
        scheduler.executeForPlayer(player, () -> {
            if (cancel.isCancelled()) {
                result.completeExceptionally(new ActionRejectedException("CANCELED"));
                return;
            }
            try {
                Object resolved = handle.setPlaceholders.invoke(null, player, req.text());
                result.complete(new PlaceholderResolveResult(req.player(), req.text(), resolved == null ? "" : String.valueOf(resolved)));
            } catch (Throwable err) {
                result.completeExceptionally(err);
            }
        }, () -> result.completeExceptionally(new ActionRejectedException("NOT_FOUND", "Player disconnected before resolving placeholders")));
    }

    private PapiHandle resolveHandle(Player player) {
        Plugin papi = Bukkit.getPluginManager().getPlugin("PlaceholderAPI");
        if (papi == null || !papi.isEnabled()) {
            cache = null;
            return null;
        }
        PapiHandle existing = cache;
        if (existing != null && existing.plugin == papi
                && existing.playerParam.isAssignableFrom(player.getClass())) {
            return existing;
        }
        try {
            Class<?> api = Class.forName("me.clip.placeholderapi.PlaceholderAPI", true, papi.getClass().getClassLoader());
            for (Method m : api.getMethods()) {
                Class<?>[] params = m.getParameterTypes();
                if ("setPlaceholders".equals(m.getName()) && Modifier.isStatic(m.getModifiers())
                        && params.length == 2 && params[1] == String.class
                        && params[0].isAssignableFrom(player.getClass())) {
                    PapiHandle next = new PapiHandle(papi, m, params[0]);
                    cache = next;
                    return next;
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static final class PapiHandle {
        final Plugin plugin;
        final Method setPlaceholders;
        final Class<?> playerParam;

        PapiHandle(Plugin plugin, Method setPlaceholders, Class<?> playerParam) {
            this.plugin = plugin;
            this.setPlaceholders = setPlaceholders;
            this.playerParam = playerParam;
        }
    }
}
