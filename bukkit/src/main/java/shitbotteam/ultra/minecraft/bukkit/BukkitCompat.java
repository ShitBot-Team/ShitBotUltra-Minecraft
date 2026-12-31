package shitbotteam.ultra.minecraft.bukkit;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import shitbotteam.ultra.minecraft.api.IdentityMode;

/**
 * Cross-version Bukkit compatibility layer spanning 1.7.10 through 26.4+.
 * Caches reflective lookups and avoids linking directly against post-1.7.10 APIs.
 */
final class BukkitCompat {
    private static final Method ONLINE_PLAYERS_METHOD = findMethod(Bukkit.class, "getOnlinePlayers");
    private static final Method BUKKIT_GET_TPS = findMethod(Bukkit.class, "getTPS");
    private static final Method BUKKIT_GET_MSPT = findMethod(Bukkit.class, "getAverageTickTime");
    private static final Method BUKKIT_OFFLINE_IF_CACHED = findMethod(Bukkit.class, "getOfflinePlayerIfCached", String.class);
    private static final Method INVENTORY_OFFHAND = findMethod(PlayerInventory.class, "getItemInOffHand");
    private static final Method MATERIAL_GET_KEY = findMethod(Material.class, "getKey");
    private static final Method META_IS_UNBREAKABLE = findMethod(ItemMeta.class, "isUnbreakable");
    private static final Method PLAYER_GET_HEALTH = findMethod(Player.class, "getHealth");

    private static final ConcurrentHashMap<Material, String> MATERIAL_ID_CACHE = new ConcurrentHashMap<Material, String>();
    private static final ConcurrentHashMap<Class<?>, Optional<Method>> META_DAMAGE_CACHE =
            new ConcurrentHashMap<Class<?>, Optional<Method>>();

    private static volatile boolean nativeTpsDisabled;
    private static volatile boolean nativeMsptDisabled;
    private static volatile boolean nmsTpsInitialized;
    private static volatile Object nmsServerRef;
    private static volatile Field nmsRecentTpsField;

    private BukkitCompat() { }

    /** Handles both {@code Player[]} (Bukkit 1.7.10) and {@code Collection<? extends Player>} (1.8-26.4). */
    static List<Player> onlinePlayers() {
        if (ONLINE_PLAYERS_METHOD == null) return Collections.emptyList();
        try {
            return extractPlayers(ONLINE_PLAYERS_METHOD.invoke(null));
        } catch (Throwable ignored) {
            return Collections.emptyList();
        }
    }

    /** Zero-allocation online player count across 1.7.10 (array) and 1.8-26.4 (Collection). */
    static int onlinePlayerCount() {
        if (ONLINE_PLAYERS_METHOD == null) return 0;
        try {
            return countPlayers(ONLINE_PLAYERS_METHOD.invoke(null));
        } catch (Throwable ignored) {
            return 0;
        }
    }

    static int countPlayers(Object raw) {
        if (raw == null) return 0;
        if (raw instanceof Collection<?>) return ((Collection<?>) raw).size();
        if (raw instanceof Object[]) return ((Object[]) raw).length;
        return 0;
    }

    static List<Player> extractPlayers(Object raw) {
        if (raw == null) return Collections.emptyList();
        if (raw instanceof Collection<?>) {
            Collection<?> col = (Collection<?>) raw;
            List<Player> list = new ArrayList<Player>(col.size());
            for (Object entry : col) {
                if (entry instanceof Player) list.add((Player) entry);
            }
            return list;
        }
        if (raw instanceof Object[]) {
            Object[] arr = (Object[]) raw;
            List<Player> list = new ArrayList<Player>(arr.length);
            for (Object entry : arr) {
                if (entry instanceof Player) list.add((Player) entry);
            }
            return list;
        }
        return Collections.emptyList();
    }

    static Player findPlayerExact(shitbotteam.ultra.minecraft.api.Player identity) {
        if (identity == null) return null;
        if (identity.identityMode() == IdentityMode.OFFLINE) {
            String targetName = identity.name();
            Player direct = Bukkit.getPlayerExact(targetName);
            if (direct != null && targetName.equals(direct.getName())) {
                return direct;
            }
            // Fallback scan directly over raw result without allocating an ArrayList (handles rare case variants).
            if (ONLINE_PLAYERS_METHOD == null) return null;
            try {
                return findExactInRaw(ONLINE_PLAYERS_METHOD.invoke(null), targetName);
            } catch (Throwable ignored) {
                return null;
            }
        }
        UUID uuid;
        try { uuid = UUID.fromString(identity.uuid()); }
        catch (IllegalArgumentException invalid) { return null; }
        Player player = Bukkit.getPlayer(uuid);
        return player != null && identity.name().equals(player.getName()) ? player : null;
    }

    static Player findExactInRaw(Object raw, String exactName) {
        if (raw == null || exactName == null) return null;
        if (raw instanceof Collection<?>) {
            for (Object entry : (Collection<?>) raw) {
                if (entry instanceof Player) {
                    Player p = (Player) entry;
                    if (exactName.equals(p.getName())) return p;
                }
            }
        } else if (raw instanceof Object[]) {
            for (Object entry : (Object[]) raw) {
                if (entry instanceof Player) {
                    Player p = (Player) entry;
                    if (exactName.equals(p.getName())) return p;
                }
            }
        }
        return null;
    }

    /** Non-blocking Paper/Folia lookup for cached offline players; returns null if unsupported or absent. */
    static OfflinePlayer getOfflinePlayerIfCached(String name) {
        if (name == null || BUKKIT_OFFLINE_IF_CACHED == null) return null;
        try {
            Object raw = BUKKIT_OFFLINE_IF_CACHED.invoke(null, name);
            return raw instanceof OfflinePlayer ? (OfflinePlayer) raw : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static ItemStack readOffhand(PlayerInventory inventory) {
        if (inventory == null || INVENTORY_OFFHAND == null) return null;
        try {
            Object raw = INVENTORY_OFFHAND.invoke(inventory);
            return raw instanceof ItemStack ? (ItemStack) raw : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Cached material key lookup avoiding repeated reflection and string allocation on every inventory slot. */
    static String materialId(Material material) {
        if (material == null) return "minecraft:air";
        String cached = MATERIAL_ID_CACHE.get(material);
        if (cached != null) return cached;
        String resolved = computeMaterialId(material);
        MATERIAL_ID_CACHE.putIfAbsent(material, resolved);
        return resolved;
    }

    private static String computeMaterialId(Material material) {
        if (MATERIAL_GET_KEY != null) {
            try {
                Object key = MATERIAL_GET_KEY.invoke(material);
                if (key != null) {
                    String s = String.valueOf(key).trim().toLowerCase(Locale.ROOT);
                    if (!s.isEmpty()) return s;
                }
            } catch (Throwable ignored) {
                // Fallback to enum name below for 1.7.10-1.12.2.
            }
        }
        String name = material.name().toLowerCase(Locale.ROOT);
        if (name.startsWith("legacy_")) name = name.substring("legacy_".length());
        return "minecraft:" + name;
    }

    @SuppressWarnings("deprecation")
    static int itemDamage(ItemStack stack, ItemMeta meta) {
        if (stack == null) return 0;
        if (meta != null) {
            Class<?> metaClass = meta.getClass();
            Optional<Method> cached = META_DAMAGE_CACHE.get(metaClass);
            if (cached == null) {
                Method found = findMethod(metaClass, "getDamage");
                cached = Optional.ofNullable(found);
                META_DAMAGE_CACHE.putIfAbsent(metaClass, cached);
            }
            if (cached.isPresent()) {
                try {
                    Object raw = cached.get().invoke(meta);
                    if (raw instanceof Number) return Math.max(0, ((Number) raw).intValue());
                } catch (Throwable ignored) {
                    // Pre-1.13 durability lives on ItemStack.
                }
            }
        }
        try { return Math.max(0, stack.getDurability()); }
        catch (Throwable ignored) { return 0; }
    }

    static boolean isUnbreakable(ItemMeta meta) {
        if (meta == null || META_IS_UNBREAKABLE == null) return false;
        try { return Boolean.TRUE.equals(META_IS_UNBREAKABLE.invoke(meta)); }
        catch (Throwable ignored) { return false; }
    }

    static double readHealth(Player player) {
        if (player == null || PLAYER_GET_HEALTH == null) return 0.0;
        try {
            Object raw = PLAYER_GET_HEALTH.invoke(player);
            if (raw instanceof Number) {
                double val = ((Number) raw).doubleValue();
                return Double.isFinite(val) && val >= 0.0 ? val : 0.0;
            }
        } catch (Throwable ignored) {
            // Ignore legacy signature mismatch.
        }
        return 0.0;
    }

    static String detectPlatformName() {
        if (BukkitSchedulerAdapter.isFolia()) return "folia";
        if (classExists("com.destroystokyo.paper.PaperConfig")
                || classExists("io.papermc.paper.configuration.Configuration")) {
            return "paper";
        }
        if (classExists("org.spigotmc.SpigotConfig")) return "spigot";
        return "bukkit";
    }

    static String detectMinecraftVersion() {
        try {
            String ver = Bukkit.getBukkitVersion();
            if (ver != null && !ver.trim().isEmpty()) {
                int dash = ver.indexOf('-');
                return dash > 0 ? ver.substring(0, dash) : ver.trim();
            }
        } catch (Throwable ignored) {
            // Fallback below.
        }
        return "unknown";
    }

    /** Reads native recent TPS array [1m, 5m, 15m] using cached reflection handles, or null if unavailable. */
    static double[] readNativeTps() {
        if (!nativeTpsDisabled && BUKKIT_GET_TPS != null) {
            try {
                Object raw = BUKKIT_GET_TPS.invoke(null);
                if (raw instanceof double[]) {
                    double[] arr = (double[]) raw;
                    if (arr.length > 0) return arr;
                }
            } catch (Throwable err) {
                if (err.getCause() instanceof UnsupportedOperationException
                        || err instanceof UnsupportedOperationException) {
                    nativeTpsDisabled = true;
                }
            }
        }
        if (!nmsTpsInitialized) {
            initNmsTpsCache();
        }
        Object server = nmsServerRef;
        Field field = nmsRecentTpsField;
        if (server == null || field == null) return null;
        try {
            Object raw = field.get(server);
            if (raw instanceof double[]) {
                double[] arr = (double[]) raw;
                if (arr.length > 0) return arr;
            }
        } catch (Throwable ignored) {
            // Unsupported server fork or Folia global region.
        }
        return null;
    }

    private static synchronized void initNmsTpsCache() {
        if (nmsTpsInitialized) return;
        try {
            Object server = Bukkit.getServer();
            Method getServer = server.getClass().getMethod("getServer");
            Object nmsServer = getServer.invoke(server);
            if (nmsServer != null) {
                Field recentTps = findField(nmsServer.getClass(), "recentTps");
                if (recentTps != null) {
                    nmsServerRef = nmsServer;
                    nmsRecentTpsField = recentTps;
                }
            }
        } catch (Throwable ignored) {
            // Cache negative lookup permanently.
        } finally {
            nmsTpsInitialized = true;
        }
    }

    static Double readNativeMspt() {
        if (nativeMsptDisabled || BUKKIT_GET_MSPT == null) return null;
        try {
            Object raw = BUKKIT_GET_MSPT.invoke(null);
            if (raw instanceof Number) {
                double val = ((Number) raw).doubleValue();
                if (Double.isFinite(val) && val >= 0.0) {
                    return Double.valueOf(Math.round(val * 100.0) / 100.0);
                }
            }
        } catch (Throwable err) {
            if (err.getCause() instanceof UnsupportedOperationException
                    || err instanceof UnsupportedOperationException) {
                nativeMsptDisabled = true;
            }
        }
        return null;
    }

    private static boolean classExists(String name) {
        try {
            Class.forName(name, false, BukkitCompat.class.getClassLoader());
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Method findMethod(Class<?> type, String name, Class<?>... params) {
        try { return type.getMethod(name, params); }
        catch (Throwable ignored) { return null; }
    }

    private static Field findField(Class<?> type, String name) {
        Class<?> cur = type;
        while (cur != null) {
            try {
                Field f = cur.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (Throwable ignored) {
                cur = cur.getSuperclass();
            }
        }
        return null;
    }
}
