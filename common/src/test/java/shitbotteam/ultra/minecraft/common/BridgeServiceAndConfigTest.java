package shitbotteam.ultra.minecraft.common;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import shitbotteam.ultra.minecraft.api.*;

import static org.junit.jupiter.api.Assertions.*;

final class BridgeServiceAndConfigTest {
    private static final String VALID_TOKEN = "0123456789abcdef0123456789abcdef";

    private static final class RecordingHost implements HostCallbacks {
        final List<String> logs = new ArrayList<String>();
        final boolean allowPlaceholder;
        final AuthProvider auth;

        RecordingHost(boolean allowPlaceholder, AuthProvider auth) {
            this.allowPlaceholder = allowPlaceholder;
            this.auth = auth;
        }

        @Override public String platformName() { return "paper"; }
        @Override public String pluginVersion() { return "0.1.0"; }
        @Override public String minecraftVersion() { return "1.21.4"; }

        @Override
        public boolean supportsCapability(String capability) {
            if (Capabilities.PLACEHOLDER_RESOLVE.equals(capability)) return allowPlaceholder;
            return Capabilities.ALL.contains(capability);
        }

        @Override public AuthProvider authProvider() { return auth; }
        @Override public void captureSnapshot(SnapshotSink sink) { sink.fail(); }
        @Override public CompletionStage<Void> broadcast(GameBroadcast message, CancellationToken c) { return CompletableFuture.completedFuture(null); }
        @Override public CompletionStage<Void> kick(GameKick kick, CancellationToken c) { return CompletableFuture.completedFuture(null); }
        @Override public CompletionStage<Void> executeCommand(GameCommand command, CancellationToken c) { return CompletableFuture.completedFuture(null); }
        @Override public CompletionStage<ServerPerformance> readPerformance(CancellationToken c) { return CompletableFuture.completedFuture(ServerPerformance.builder().onlinePlayers(0).maxPlayers(10).build()); }
        @Override public void logInfo(String message) { logs.add("INFO:" + message); }
        @Override public void logWarn(String message) { logs.add("WARN:" + message); }
        @Override public void logError(String message) { logs.add("ERROR:" + message); }
    }

    private static BridgeConfig makeConfig(String token, IdentityMode mode, boolean failClosed, boolean pwReset, boolean pwChange) {
        return new BridgeConfig(
                "ws://127.0.0.1:1/bridge/v1",
                "survival",
                "main",
                "survival",
                mode,
                token,
                Duration.ofSeconds(2),
                true,
                true,
                failClosed,
                true,
                "#qq ",
                true,
                false,
                15,
                true,
                true,
                true,
                true,
                true,
                true,
                true,
                pwReset,
                pwChange,
                "authme",
                true);
    }

    @Test
    void ensureDefaultConfigAndLoadHandleBomCrlfAndEnvFallback(@TempDir Path tempDir) throws Exception {
        Path created = SimpleYamlConfig.ensureDefaultConfig(tempDir, getClass().getClassLoader());
        assertTrue(Files.exists(created));
        BridgeConfig parsedDefault = SimpleYamlConfig.load(created);
        assertEquals("survival", parsedDefault.nodeId());
        assertFalse(parsedDefault.hasToken());
        assertFalse(parsedDefault.passwordResetEnabled());

        // Existing config must not be overwritten.
        Files.write(created, ("\uFEFFcore:\r\n  endpoint: \"ws://127.0.0.1:17880/bridge/v1\"\r\n"
                + "  node-id: \"custom\"\r\n"
                + "  token: null\r\n"
                + "roles:\r\n"
                + "  forward-chat: false\r\n").getBytes(StandardCharsets.UTF_8));
        SimpleYamlConfig.ensureDefaultConfig(tempDir, getClass().getClassLoader());
        BridgeConfig parsedBom = SimpleYamlConfig.parse(
                new String(Files.readAllBytes(created), StandardCharsets.UTF_8),
                VALID_TOKEN);
        assertEquals("custom", parsedBom.nodeId());
        assertEquals(VALID_TOKEN, parsedBom.token());
        assertFalse(parsedBom.forwardChat());

        assertThrows(BridgeConfigException.class, () -> SimpleYamlConfig.load(tempDir.resolve("missing.yml")));
        assertThrows(BridgeConfigException.class, () -> SimpleYamlConfig.parse("roles:\n  login-gate: maybe\n", null));
        assertThrows(BridgeConfigException.class, () -> SimpleYamlConfig.parse("core:\n  request-timeout-ms: abc\n", null));
        assertThrows(BridgeConfigException.class, () -> SimpleYamlConfig.parse("core:\n  node-id: \"a\" extra\n", null));
        assertThrows(BridgeConfigException.class, () -> SimpleYamlConfig.parse("core:\n  node-id: \"\\z\"\n", null));
    }

    @Test
    void commandTextAndVersionAdviceCoverAllStatuses() {
        assertTrue(CommandText.usage().contains("/sbu status"));
        assertTrue(CommandText.noPermission().contains(CommandText.ADMIN_PERMISSION));
        assertTrue(CommandText.statusLine(null).contains("尚未启动"));
        assertTrue(CommandText.reloading().contains("重新加载"));
        assertTrue(CommandText.reloaded(null).contains("已重载"));
        assertFalse(CommandText.reloadFailed("line1\nline2").contains("\n"));

        assertEquals("未知", CoreVersionAdvice.compatibilityBadge(null));
        assertEquals("最新", CoreVersionAdvice.compatibilityBadge(new CompatibilityInfo(
                CompatibilityInfo.Status.LATEST, "1.0.0", 1, 1, 1, 1, "0.2.0", "0.1.0",
                "0.2.0", "0.2.0", "", "", false, false, "ok", "", java.util.Collections.<String>emptyList())));
        assertEquals("兼容", CoreVersionAdvice.compatibilityBadge(new CompatibilityInfo(
                CompatibilityInfo.Status.COMPATIBLE, "1.0.0", 1, 1, 1, 1, "", "0.1.0",
                "0.2.0", "0.2.0", "", "", false, true, "legacy compatible", "", java.util.Collections.<String>emptyList())));
        assertEquals("可更新", CoreVersionAdvice.compatibilityBadge(new CompatibilityInfo(
                CompatibilityInfo.Status.OUTDATED, "1.0.0", 1, 1, 1, 1, "0.1.0", "0.1.0",
                "0.1.0", "0.2.0", "", "", false, true, "update available", "https://example.com/rel", java.util.Collections.<String>emptyList())));
        assertEquals("较新(兼容)", CoreVersionAdvice.compatibilityBadge(new CompatibilityInfo(
                CompatibilityInfo.Status.AHEAD, "1.0.0", 1, 1, 1, 1, "0.3.0", "0.1.0",
                "0.2.0", "0.2.0", "", "", false, false, "ahead", "", java.util.Collections.<String>emptyList())));

        String outdated = CoreVersionAdvice.formatOutdated(new CompatibilityInfo(
                CompatibilityInfo.Status.OUTDATED, "1.0.0", 1, 1, 1, 1, "0.1.0", "0.1.0",
                "0.1.0", "0.2.0", "", "", false, true, "upgrade to 0.2.0", "https://example.com/mc-api", java.util.Collections.<String>emptyList()));
        assertTrue(outdated.contains("0.2.0") && outdated.contains("https://example.com/mc-api"));

        ConnectionStatus ready = new ConnectionStatus(
                ConnectionState.READY, "s1", 0, null, "", "",
                new CompatibilityInfo(CompatibilityInfo.Status.LATEST, "1.0.0", 1, 1, 1, 1, "0.2.0", "0.1.0",
                        "0.2.0", "0.2.0", "", "", false, false, "ok", "", java.util.Collections.<String>emptyList()));
        assertTrue(CoreVersionAdvice.formatReady(ready).contains("1.0.0"));
        assertFalse(CoreVersionAdvice.isIncompatibleFailure(ready));
    }

    @Test
    void bridgeServiceGatesTokenMissingFailPolicyAndCapabilities() throws Exception {
        RecordingHost noAuthHost = new RecordingHost(false, null);

        // Missing token: fail-closed denies; fail-open allows.
        try (BridgeService closedMissing = new BridgeService(makeConfig("", IdentityMode.OFFLINE, true, false, false), noAuthHost)) {
            assertFalse(closedMissing.isReady());
            assertFalse(closedMissing.client().isPresent());
            assertTrue(closedMissing.describeStatus().contains("Token"));
            assertFalse(closedMissing.authorizeLogin("Steve", null).get().allowed());
        }
        try (BridgeService openMissing = new BridgeService(makeConfig("", IdentityMode.OFFLINE, false, false, false), noAuthHost)) {
            assertTrue(openMissing.authorizeLogin("Steve", null).get().allowed());
        }

        // Valid token: password.* and unsupported placeholder.resolve are NOT registered when unavailable.
        try (BridgeService svc = new BridgeService(makeConfig(VALID_TOKEN, IdentityMode.ONLINE, true, true, true), noAuthHost)) {
            assertTrue(svc.client().isPresent());
            assertFalse(svc.registeredCapabilities().contains(Capabilities.PASSWORD_RESET));
            assertFalse(svc.registeredCapabilities().contains(Capabilities.PASSWORD_CHANGE));
            assertFalse(svc.registeredCapabilities().contains(Capabilities.PLACEHOLDER_RESOLVE));
            assertTrue(svc.registeredCapabilities().contains(Capabilities.CHAT_SEND));
            assertTrue(svc.registeredCapabilities().contains(Capabilities.INVENTORY_READ));
            assertFalse(svc.describeStatus().contains(VALID_TOKEN));
            assertThrows(IllegalArgumentException.class, () -> svc.makePlayer("Steve", null));
            UUID uuid = UUID.fromString("12345678-1234-5678-1234-567812345678");
            assertEquals(IdentityMode.ONLINE, svc.makePlayer("Steve", uuid).identityMode());
            svc.close(); // Idempotent close check.
        }

        // Available AuthProvider + placeholder host enables password.* and placeholder.resolve.
        AuthProvider readyAuth = new AuthProvider() {
            @Override public String id() { return "MockAuth"; }
            @Override public boolean isAvailable() { return true; }
            @Override public CompletionStage<PasswordOperationResult> resetPassword(PasswordResetRequest r, CancellationToken c, boolean f) {
                return CompletableFuture.completedFuture(PasswordOperationResult.accepted(r.player(), "MockAuth", f, "ok"));
            }
            @Override public CompletionStage<PasswordOperationResult> changePassword(PasswordChangeRequest r, CancellationToken c) {
                return CompletableFuture.completedFuture(PasswordOperationResult.accepted(r.player(), "MockAuth", false, "ok"));
            }
        };
        RecordingHost fullHost = new RecordingHost(true, readyAuth);
        try (BridgeService fullSvc = new BridgeService(makeConfig(VALID_TOKEN, IdentityMode.FORWARDED, true, true, true), fullHost)) {
            assertTrue(fullSvc.registeredCapabilities().contains(Capabilities.PASSWORD_RESET));
            assertTrue(fullSvc.registeredCapabilities().contains(Capabilities.PASSWORD_CHANGE));
            assertTrue(fullSvc.registeredCapabilities().contains(Capabilities.PLACEHOLDER_RESOLVE));
        }
    }
}
