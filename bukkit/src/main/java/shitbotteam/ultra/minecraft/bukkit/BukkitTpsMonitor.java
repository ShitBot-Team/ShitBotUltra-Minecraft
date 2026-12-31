package shitbotteam.ultra.minecraft.bukkit;

import org.bukkit.Bukkit;
import shitbotteam.ultra.minecraft.api.ServerPerformance;
import shitbotteam.ultra.minecraft.common.JvmTelemetry;

/**
 * Samples TPS / MSPT using Paper/Spigot native APIs where available and falls back to
 * a lightweight tick-delta ring buffer so Bukkit 1.7.10-26.4 and Folia all report metrics.
 */
final class BukkitTpsMonitor {
    private static final int MAX_SAMPLES = 900;
    private final BukkitSchedulerAdapter scheduler;
    private final double[] samples = new double[MAX_SAMPLES];
    private volatile BukkitSchedulerAdapter.CancellableTask tickerTask;
    private int count;
    private int cursor;
    private long lastSampleNanos;

    BukkitTpsMonitor(BukkitSchedulerAdapter scheduler) {
        this.scheduler = scheduler;
    }

    void start() {
        stop();
        tickerTask = scheduler.runGlobalAtFixedRate(this::recordTick, 20L, 20L);
    }

    void stop() {
        BukkitSchedulerAdapter.CancellableTask task = this.tickerTask;
        this.tickerTask = null;
        if (task != null) {
            task.cancel();
        }
    }

    private synchronized void recordTick() {
        long now = System.nanoTime();
        if (lastSampleNanos != 0L) {
            double elapsedSeconds = (now - lastSampleNanos) / 1_000_000_000.0;
            if (elapsedSeconds > 0.05) {
                double tps = Math.min(20.0, 20.0 / elapsedSeconds);
                samples[cursor] = tps;
                cursor = (cursor + 1) % MAX_SAMPLES;
                if (count < MAX_SAMPLES) count++;
            }
        }
        lastSampleNanos = now;
    }

    ServerPerformance sample() {
        ServerPerformance.Builder builder = ServerPerformance.builder();
        JvmTelemetry.populateSystem(builder);

        double[] nativeTps = BukkitCompat.readNativeTps();
        if (nativeTps != null && nativeTps.length > 0 && validMetric(nativeTps[0])) {
            builder.tps(round2(Math.min(20.0, nativeTps[0])));
            if (nativeTps.length > 1 && validMetric(nativeTps[1])) {
                builder.tps5Minutes(round2(Math.min(20.0, nativeTps[1])));
            }
            if (nativeTps.length > 2 && validMetric(nativeTps[2])) {
                builder.tps15Minutes(round2(Math.min(20.0, nativeTps[2])));
            }
        } else {
            Double t1 = averageLast(60);
            Double t5 = averageLast(300);
            Double t15 = averageLast(900);
            builder.tps(t1);
            if (t5 != null) builder.tps5Minutes(t5);
            if (t15 != null) builder.tps15Minutes(t15);
        }

        Double mspt = BukkitCompat.readNativeMspt();
        if (mspt != null) builder.mspt(mspt);

        builder.onlinePlayers(BukkitCompat.onlinePlayerCount());
        builder.maxPlayers(Math.max(0, Bukkit.getMaxPlayers()));
        return builder.build();
    }

    private synchronized Double averageLast(int window) {
        int n = Math.min(window, count);
        if (n <= 0) return null;
        double sum = 0.0;
        for (int i = 0; i < n; i++) {
            int idx = (cursor - 1 - i + MAX_SAMPLES) % MAX_SAMPLES;
            sum += samples[idx];
        }
        return round2(Math.min(20.0, sum / n));
    }

    private static boolean validMetric(double v) {
        return Double.isFinite(v) && v >= 0.0;
    }

    private static Double round2(double v) {
        return Double.valueOf(Math.round(v * 100.0) / 100.0);
    }
}
