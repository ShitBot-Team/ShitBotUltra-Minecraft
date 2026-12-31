package shitbotteam.ultra.minecraft.common;

import org.junit.jupiter.api.Test;
import shitbotteam.ultra.minecraft.api.IdentityMode;

import static org.junit.jupiter.api.Assertions.*;

final class BridgeConfigTest {
    private static final String VALID_TOKEN = "0123456789abcdef0123456789abcdef";

    @Test
    void parsesValidConfigAndEnvTokenFallbackWithoutLeakingSecrets() {
        String yaml = "core:\n"
                + "  endpoint: ws://127.0.0.1:17880/bridge/v1\n"
                + "  node-id: survival-1\n"
                + "  network-id: main\n"
                + "  server-id: survival\n"
                + "  identity-mode: online\n"
                + "  token: \"\"\n"
                + "  request-timeout-ms: 4000\n"
                + "roles:\n"
                + "  session-authority: false\n"
                + "  login-gate: true\n"
                + "  fail-closed: true\n"
                + "  forward-chat: true\n"
                + "  chat-prefix: \"#qq \"\n"
                + "telemetry:\n"
                + "  enabled: true\n"
                + "  interval-seconds: 20\n"
                + "actions:\n"
                + "  password-reset: true\n";

        BridgeConfig cfg = SimpleYamlConfig.parse(yaml, VALID_TOKEN);
        assertEquals("survival-1", cfg.nodeId());
        assertEquals(IdentityMode.ONLINE, cfg.identityMode());
        assertTrue(cfg.hasToken());
        assertEquals(VALID_TOKEN, cfg.token());
        assertEquals("#qq ", cfg.chatPrefix());
        assertFalse(cfg.sessionAuthority());
        assertTrue(cfg.passwordResetEnabled());
        assertFalse(cfg.passwordChangeEnabled());
        assertEquals(20, cfg.telemetryIntervalSeconds());
        assertFalse(cfg.toString().contains(VALID_TOKEN));
    }

    @Test
    void rejectsInvalidTokenModeAndYamlDuplicates() {
        assertThrows(BridgeConfigException.class, () -> SimpleYamlConfig.parse(
                "core:\n  token: short\n", null));
        assertThrows(BridgeConfigException.class, () -> SimpleYamlConfig.parse(
                "core:\n  identity-mode: invalid\n", null));
        assertThrows(BridgeConfigException.class, () -> SimpleYamlConfig.parse(
                "core:\n  request-timeout-ms: 50\n", null));
        assertThrows(BridgeConfigException.class, () -> SimpleYamlConfig.parse(
                "core:\n  node-id: a\n  node-id: b\n", null));
        assertThrows(BridgeConfigException.class, () -> SimpleYamlConfig.parse(
                "core:\n  node-id: a\ncore:\n  node-id: b\n", null));
        assertThrows(BridgeConfigException.class, () -> SimpleYamlConfig.parse(
                "core:\n\tnode-id: a\n", null));
        assertThrows(BridgeConfigException.class, () -> SimpleYamlConfig.parse(
                "core:\n  node-id: &anchor a\n", null));
        assertThrows(BridgeConfigException.class, () -> SimpleYamlConfig.parse(
                "core:\n  node-id: \"unterminated\n", null));
        assertThrows(BridgeConfigException.class, () -> SimpleYamlConfig.parse(
                "telemetry:\n  interval-seconds: 2\n", null));
    }

    @Test
    void parsesBundledDefaultConfigCommentsAndQuotes() {
        String yaml = "# header comment\n"
                + "core:\n"
                + "  endpoint: \"ws://127.0.0.1:17880/bridge/v1\" # inline comment\n"
                + "  node-id: 'survival-1'\n"
                + "  token: \"\"\n"
                + "roles:\n"
                + "  chat-prefix: '#bot''s '\n"
                + "  forward-chat: true\n";
        BridgeConfig cfg = SimpleYamlConfig.parse(yaml, null);
        assertEquals("ws://127.0.0.1:17880/bridge/v1", cfg.endpoint());
        assertEquals("survival-1", cfg.nodeId());
        assertEquals("#bot's ", cfg.chatPrefix());
        assertFalse(cfg.hasToken());
    }

    @Test
    void textFormatAppliesPrefixAndStripsColors() {
        assertEquals("hello", TextFormat.applyChatPrefix("#qq hello", "#qq "));
        assertNull(TextFormat.applyChatPrefix("hello", "#qq "));
        assertNull(TextFormat.applyChatPrefix("#qq    ", "#qq "));
        assertEquals("all", TextFormat.applyChatPrefix("all", ""));
        assertEquals("Survival", TextFormat.stripLegacyColors("§a&lSurvival"));
    }
}
