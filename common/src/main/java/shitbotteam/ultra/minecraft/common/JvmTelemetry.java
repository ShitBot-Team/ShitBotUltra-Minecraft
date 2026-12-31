package shitbotteam.ultra.minecraft.common;

import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.lang.reflect.Method;
import shitbotteam.ultra.minecraft.api.ServerPerformance;

/** Pure Java 8 helper populating JVM and optional host CPU/system memory metrics. */
public final class JvmTelemetry {
    private static final OperatingSystemMXBean OS_BEAN = ManagementFactory.getOperatingSystemMXBean();
    private static final Method CPU_LOAD = findDoubleGetter("getProcessCpuLoad", "getCpuLoad");
    private static final Method TOTAL_MEMORY = findLongGetter("getTotalMemorySize", "getTotalPhysicalMemorySize");
    private static final Method FREE_MEMORY = findLongGetter("getFreeMemorySize", "getFreePhysicalMemorySize");

    private JvmTelemetry() { }

    public static ServerPerformance.Builder populateSystem(ServerPerformance.Builder builder) {
        builder.currentJvmMemory();
        Double cpu = readCpuPercent();
        if (cpu != null) {
            builder.cpuPercent(cpu);
        }
        long total = readLong(TOTAL_MEMORY);
        long free = readLong(FREE_MEMORY);
        if (total > 0L && free >= 0L && total >= free) {
            builder.systemTotalMemoryBytes(total);
            builder.systemUsedMemoryBytes(total - free);
        }
        return builder;
    }

    static Double readCpuPercent() {
        if (CPU_LOAD == null || OS_BEAN == null) return null;
        try {
            Object raw = CPU_LOAD.invoke(OS_BEAN);
            if (!(raw instanceof Number)) return null;
            double value = ((Number) raw).doubleValue();
            if (!Double.isFinite(value) || value < 0.0) return null;
            double pct = Math.min(100.0, value * 100.0);
            return Double.valueOf(Math.round(pct * 10.0) / 10.0);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long readLong(Method method) {
        if (method == null || OS_BEAN == null) return 0L;
        try {
            Object raw = method.invoke(OS_BEAN);
            if (!(raw instanceof Number)) return 0L;
            long value = ((Number) raw).longValue();
            return value >= 0L ? value : 0L;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static Method findDoubleGetter(String... names) {
        if (OS_BEAN == null) return null;
        for (String name : names) {
            try {
                Method m = OS_BEAN.getClass().getMethod(name);
                m.setAccessible(true);
                return m;
            } catch (Throwable ignored) {
                // Try the next JDK generation name.
            }
        }
        return null;
    }

    private static Method findLongGetter(String... names) {
        if (OS_BEAN == null) return null;
        for (String name : names) {
            try {
                Method m = OS_BEAN.getClass().getMethod(name);
                m.setAccessible(true);
                return m;
            } catch (Throwable ignored) {
                // Try the next JDK generation name.
            }
        }
        return null;
    }
}
