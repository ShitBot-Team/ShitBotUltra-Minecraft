package shitbotteam.ultra.minecraft.common;

import org.junit.jupiter.api.Test;
import shitbotteam.ultra.minecraft.api.CompatibilityInfo;
import shitbotteam.ultra.minecraft.api.ConnectionState;
import shitbotteam.ultra.minecraft.api.ConnectionStatus;
import shitbotteam.ultra.minecraft.api.ServerPerformance;

import static org.junit.jupiter.api.Assertions.*;

final class JvmAndCompatTest {
    @Test
    void jvmTelemetryPopulatesValidMemoryAndOptionalCpu() {
        ServerPerformance perf = JvmTelemetry.populateSystem(ServerPerformance.builder())
                .onlinePlayers(3)
                .maxPlayers(20)
                .build();
        assertTrue(perf.maxMemoryBytes() > 0L);
        assertTrue(perf.usedMemoryBytes() >= 0L);
        assertEquals(3, perf.onlinePlayers());
        assertEquals(20, perf.maxPlayers());
        if (perf.cpuPercent() != null) {
            assertTrue(perf.cpuPercent() >= 0.0 && perf.cpuPercent() <= 100.0);
        }
    }

    @Test
    void versionAdviceFormatsIncompatibleAndOutdatedMessages() {
        CompatibilityInfo incompat = CompatibilityInfo.incompatible(
                "2.0.0", 2, 2, 2, 1, "0.2.0", "0.1.0", "0.3.0", "0.3.0",
                "Core v2 requires MC API >= 0.3.0",
                "https://github.com/ShitBot-Team/ShitBotUltra-MC-API/releases");
        ConnectionStatus status = new ConnectionStatus(
                ConnectionState.FAILED, "", 0, null,
                "INCOMPATIBLE_VERSION", "Core v2 requires MC API >= 0.3.0", incompat);
        assertTrue(CoreVersionAdvice.isIncompatibleFailure(status));
        assertEquals("不适配·需更新", CoreVersionAdvice.compatibilityBadge(incompat));
        String formatted = CoreVersionAdvice.formatIncompatible(status);
        assertTrue(formatted.contains("0.3.0"));
        assertTrue(formatted.contains("https://github.com/ShitBot-Team/ShitBotUltra-MC-API/releases"));
    }

    @Test
    void pluginInfoLoadsFilteredVersionsFromParentPom() {
        assertFalse(PluginInfo.VERSION.isEmpty());
        assertNotEquals("unknown", PluginInfo.VERSION);
        assertFalse(PluginInfo.VERSION.contains("${"));
        assertFalse(PluginInfo.MC_API_VERSION.isEmpty());
        assertNotEquals("unknown", PluginInfo.MC_API_VERSION);
        assertFalse(PluginInfo.MC_API_VERSION.contains("${"));
    }
}
