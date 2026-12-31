package shitbotteam.ultra.minecraft.bukkit;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Dispatches tasks on classic Bukkit threads (1.7.10-26.4) or Folia global/region/entity/async
 * schedulers via runtime reflection so one JAR runs across every Bukkit derivative.
 */
final class BukkitSchedulerAdapter {
    private static final String[] FOLIA_MARKERS = {
            "io.papermc.paper.threadedregions.ThreadedRegionization",
            "io.papermc.paper.threadedregions.RegionizedServer"
    };
    private static final boolean FOLIA = detectFolia(BukkitSchedulerAdapter.class.getClassLoader());
    private static final Runnable NOOP = () -> { };

    private final Plugin plugin;
    private final Object globalScheduler;
    private final Object regionScheduler;
    private final Object asyncScheduler;
    private final Method globalExecute;
    private final Method globalRunAtFixedRate;
    private final Method globalCancelTasks;
    private final Method regionEntityExecute;
    private final Method asyncRunNow;
    private final Method asyncCancelTasks;
    private final Method entitySchedulerGetter;
    private final Method entitySchedulerExecute;
    private final Method entitySchedulerOwned;
    private final Method globalTickCheck;
    private final Method ownedRegionCheck;
    private final Set<CancellableTask> trackedTasks = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean shutdown = new AtomicBoolean();
    private final AtomicBoolean warnedMissingGlobal = new AtomicBoolean();
    private final AtomicBoolean warnedMissingEntity = new AtomicBoolean();
    private volatile ScheduledThreadPoolExecutor fallbackAsyncPool;

    interface CancellableTask {
        void cancel();
    }

    BukkitSchedulerAdapter(JavaPlugin plugin) {
        this.plugin = plugin;
        if (FOLIA) {
            Method globalGetter = staticMethodOrNull("getGlobalRegionScheduler");
            Method regionGetter = staticMethodOrNull("getRegionScheduler");
            Method asyncGetter = staticMethodOrNull("getAsyncScheduler");
            this.globalTickCheck = staticMethodOrNull("isGlobalTickThread");
            this.ownedRegionCheck = staticMethodOrNull("isOwnedByCurrentRegion", Entity.class);
            this.globalScheduler = globalGetter == null ? null : invokeSafe(globalGetter, null);
            this.regionScheduler = regionGetter == null ? null : invokeSafe(regionGetter, null);
            this.asyncScheduler = asyncGetter == null ? null : invokeSafe(asyncGetter, null);
            this.globalExecute = globalScheduler == null ? null : executeMethod(globalScheduler.getClass(), 2);
            Method fixedRate = globalScheduler == null ? null
                    : methodOrNull(globalScheduler.getClass(), "runAtFixedRate", Plugin.class, Consumer.class, long.class, long.class);
            if (fixedRate == null && globalScheduler != null) {
                fixedRate = methodOrNull(globalScheduler.getClass(), "runAtFixedRate", Plugin.class, Runnable.class, long.class, long.class);
            }
            this.globalRunAtFixedRate = fixedRate;
            this.globalCancelTasks = globalScheduler == null ? null
                    : methodOrNull(globalScheduler.getClass(), "cancelTasks", Plugin.class);
            this.regionEntityExecute = regionScheduler == null ? null : executeMethod(regionScheduler.getClass(), 3);
            this.asyncRunNow = asyncScheduler == null ? null
                    : methodOrNull(asyncScheduler.getClass(), "runNow", Plugin.class, Consumer.class);
            this.asyncCancelTasks = asyncScheduler == null ? null
                    : methodOrNull(asyncScheduler.getClass(), "cancelTasks", Plugin.class);
            this.entitySchedulerGetter = methodOrNull(Entity.class, "getScheduler");
            if (entitySchedulerGetter != null) {
                Class<?> schedulerType = entitySchedulerGetter.getReturnType();
                this.entitySchedulerExecute = executeMethod(schedulerType, 4);
                this.entitySchedulerOwned = methodOrNull(schedulerType, "isOwnedByCurrentRegion");
            } else {
                this.entitySchedulerExecute = null;
                this.entitySchedulerOwned = null;
            }
        } else {
            this.globalScheduler = null;
            this.regionScheduler = null;
            this.asyncScheduler = null;
            this.globalExecute = null;
            this.globalRunAtFixedRate = null;
            this.globalCancelTasks = null;
            this.regionEntityExecute = null;
            this.asyncRunNow = null;
            this.asyncCancelTasks = null;
            this.entitySchedulerGetter = null;
            this.entitySchedulerExecute = null;
            this.entitySchedulerOwned = null;
            this.globalTickCheck = null;
            this.ownedRegionCheck = null;
        }
    }

    static boolean isFolia() { return FOLIA; }

    /** Runs off-tick work using Folia's native AsyncScheduler or a lazy daemon pool on classic Bukkit. */
    void executeAsync(Runnable task) {
        if (task == null || shutdown.get()) return;
        Runnable guarded = () -> {
            if (shutdown.get()) return;
            try {
                task.run();
            } catch (Throwable err) {
                plugin.getLogger().warning("Async task failed: " + err.getMessage());
            }
        };
        if (FOLIA && asyncScheduler != null && asyncRunNow != null) {
            try {
                Consumer<Object> adapter = ignored -> guarded.run();
                asyncRunNow.invoke(asyncScheduler, plugin, adapter);
                return;
            } catch (Throwable ignored) {
                // Fall back to bounded daemon pool below if AsyncScheduler rejects or differs.
            }
        }
        ScheduledThreadPoolExecutor pool = asyncPool();
        if (pool == null || pool.isShutdown()) return;
        try {
            pool.execute(guarded);
        } catch (RuntimeException ignored) {
            // Shutting down.
        }
    }

    void executeGlobal(Runnable task) {
        if (task == null || shutdown.get()) return;
        if (isGlobalTickThread()) {
            task.run();
            return;
        }
        if (FOLIA) {
            if (globalExecute != null && globalScheduler != null) {
                invoke(globalExecute, globalScheduler, plugin, task);
                return;
            }
            if (warnedMissingGlobal.compareAndSet(false, true)) {
                plugin.getLogger().warning("Folia global region scheduler is unavailable; global task rejected safely.");
            }
            throw new IllegalStateException("Folia global region scheduler is unavailable");
        }
        if (Bukkit.isPrimaryThread()) {
            task.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    void executeForPlayer(Player player, Runnable task, Runnable retired) {
        final Runnable onRetired = retired == null ? NOOP : retired;
        if (player == null || task == null || shutdown.get()) {
            onRetired.run();
            return;
        }
        final AtomicBoolean claimed = new AtomicBoolean();
        final Runnable guardedTask = () -> { if (claimed.compareAndSet(false, true)) task.run(); };
        final Runnable guardedRetired = () -> { if (claimed.compareAndSet(false, true)) onRetired.run(); };

        if (!FOLIA) {
            executeGlobal(guardedTask);
            return;
        }
        boolean owned = false;
        try {
            owned = isOwnedByCurrentRegion(player);
        } catch (Throwable ignored) {
            // Fall through to entity scheduler.
        }
        if (owned) {
            guardedTask.run();
            return;
        }
        Object entityScheduler = entitySchedulerGetter == null ? null : invokeSafe(entitySchedulerGetter, player);
        if (entityScheduler != null && entitySchedulerExecute != null) {
            Object scheduled = invokeSafe(entitySchedulerExecute, entityScheduler,
                    plugin, guardedTask, guardedRetired, Long.valueOf(0L));
            if (Boolean.TRUE.equals(scheduled)) return;
            if (Boolean.FALSE.equals(scheduled)) {
                guardedRetired.run();
                return;
            }
        }
        if (regionEntityExecute != null && regionScheduler != null) {
            try {
                invoke(regionEntityExecute, regionScheduler, plugin, player, guardedTask);
                return;
            } catch (Throwable ignored) {
                // Fall through to retired callback.
            }
        }
        if (warnedMissingEntity.compareAndSet(false, true)) {
            plugin.getLogger().warning("Folia entity scheduler is unavailable; player-owned task skipped safely.");
        }
        guardedRetired.run();
    }

    /** Sends a command reply safely on the owning thread for players, or directly for console. */
    void sendMessage(CommandSender sender, String message) {
        if (sender == null || message == null || shutdown.get()) return;
        if (sender instanceof Player) {
            executeForPlayer((Player) sender, () -> sender.sendMessage(message), NOOP);
            return;
        }
        if (FOLIA) {
            sender.sendMessage(message);
        } else {
            executeGlobal(() -> sender.sendMessage(message));
        }
    }

    CancellableTask runGlobalAtFixedRate(Runnable task, long initialDelayTicks, long periodTicks) {
        if (task == null || shutdown.get()) return () -> { };
        long delay = Math.max(1L, initialDelayTicks);
        long period = Math.max(1L, periodTicks);
        Object rawTask;
        if (FOLIA) {
            if (globalRunAtFixedRate == null || globalScheduler == null) {
                return () -> { };
            }
            Object arg = Consumer.class.isAssignableFrom(globalRunAtFixedRate.getParameterTypes()[1])
                    ? (Consumer<Object>) ignored -> task.run()
                    : task;
            rawTask = invokeSafe(globalRunAtFixedRate, globalScheduler, plugin, arg, Long.valueOf(delay), Long.valueOf(period));
        } else {
            rawTask = Bukkit.getScheduler().runTaskTimer(plugin, task, delay, period);
        }
        if (rawTask == null) return () -> { };
        final Method cancelMethod = methodOrNull(rawTask.getClass(), "cancel");
        final AtomicBoolean cancelled = new AtomicBoolean();
        final CancellableTask[] holder = new CancellableTask[1];
        CancellableTask handle = () -> {
            if (!cancelled.compareAndSet(false, true)) return;
            trackedTasks.remove(holder[0]);
            if (cancelMethod != null) {
                invokeSafe(cancelMethod, rawTask);
            }
        };
        holder[0] = handle;
        trackedTasks.add(handle);
        return handle;
    }

    void shutdown() {
        if (!shutdown.compareAndSet(false, true)) return;
        for (CancellableTask task : trackedTasks) {
            try { task.cancel(); } catch (Throwable ignored) { }
        }
        trackedTasks.clear();
        if (FOLIA) {
            if (globalScheduler != null && globalCancelTasks != null) {
                invokeSafe(globalCancelTasks, globalScheduler, plugin);
            }
            if (asyncScheduler != null && asyncCancelTasks != null) {
                invokeSafe(asyncCancelTasks, asyncScheduler, plugin);
            }
        }
        ScheduledThreadPoolExecutor pool = this.fallbackAsyncPool;
        if (pool != null) {
            pool.shutdownNow();
        }
    }

    boolean isGlobalTickThread() {
        if (FOLIA && globalTickCheck != null) {
            return Boolean.TRUE.equals(invokeSafe(globalTickCheck, null));
        }
        if (FOLIA) {
            return false;
        }
        return Bukkit.isPrimaryThread();
    }

    boolean isOwnedByCurrentRegion(Player player) {
        if (player == null) return false;
        if (!FOLIA) return Bukkit.isPrimaryThread();
        if (ownedRegionCheck != null) {
            return Boolean.TRUE.equals(invokeSafe(ownedRegionCheck, null, player));
        }
        Object entityScheduler = entitySchedulerGetter == null ? null : invokeSafe(entitySchedulerGetter, player);
        if (entityScheduler != null && entitySchedulerOwned != null) {
            return Boolean.TRUE.equals(invokeSafe(entitySchedulerOwned, entityScheduler));
        }
        return false;
    }

    private ScheduledThreadPoolExecutor asyncPool() {
        ScheduledThreadPoolExecutor current = this.fallbackAsyncPool;
        if (current != null) return current;
        synchronized (this) {
            if (shutdown.get()) return null;
            if (this.fallbackAsyncPool == null) {
                final AtomicInteger seq = new AtomicInteger();
                ThreadFactory factory = r -> {
                    Thread t = new Thread(r, "sbu-bukkit-async-" + seq.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                };
                ScheduledThreadPoolExecutor created = new ScheduledThreadPoolExecutor(2, factory);
                created.setKeepAliveTime(60L, TimeUnit.SECONDS);
                created.allowCoreThreadTimeOut(true);
                created.setRemoveOnCancelPolicy(true);
                this.fallbackAsyncPool = created;
            }
            return this.fallbackAsyncPool;
        }
    }

    static boolean detectFolia(ClassLoader loader) {
        for (String marker : FOLIA_MARKERS) {
            try {
                Class.forName(marker, false, loader);
                return true;
            } catch (Throwable ignored) {
                // Try next marker.
            }
        }
        return false;
    }

    static Method executeMethod(Class<?> owner, int paramCount) {
        for (Method m : owner.getMethods()) {
            if (!"execute".equals(m.getName())) continue;
            Class<?>[] params = m.getParameterTypes();
            if (params.length != paramCount || !params[0].isAssignableFrom(Plugin.class)) continue;
            if (paramCount == 2 && params[1].isAssignableFrom(Runnable.class)) return m;
            if (paramCount == 3 && params[1].isAssignableFrom(Entity.class) && params[2].isAssignableFrom(Runnable.class)) return m;
            if (paramCount == 4 && params[1].isAssignableFrom(Runnable.class) && params[2].isAssignableFrom(Runnable.class)
                    && (params[3] == long.class || params[3] == Long.class)) return m;
        }
        return null;
    }

    private static Method staticMethodOrNull(String name, Class<?>... params) {
        try { return Bukkit.class.getMethod(name, params); }
        catch (Throwable ignored) { return null; }
    }

    private static Method methodOrNull(Class<?> owner, String name, Class<?>... params) {
        try { return owner.getMethod(name, params); }
        catch (Throwable ignored) { return null; }
    }

    private static Object invokeSafe(Method method, Object target, Object... args) {
        try { return method.invoke(target, args); }
        catch (Throwable ignored) { return null; }
    }

    private static Object invoke(Method method, Object target, Object... args) {
        try {
            return method.invoke(target, args);
        } catch (IllegalAccessException err) {
            throw new IllegalStateException("Reflective Folia scheduler call failed", err);
        } catch (InvocationTargetException err) {
            Throwable cause = err.getCause();
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new IllegalStateException("Reflective Folia scheduler call failed", cause);
        }
    }
}
