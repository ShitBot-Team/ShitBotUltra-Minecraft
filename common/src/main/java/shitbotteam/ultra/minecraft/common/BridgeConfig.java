package shitbotteam.ultra.minecraft.common;

import java.time.Duration;
import java.util.Objects;
import shitbotteam.ultra.minecraft.api.IdentityMode;
import shitbotteam.ultra.minecraft.api.Protocol;

/** Immutable validated node configuration shared across all Minecraft platforms. */
public final class BridgeConfig {
    private final String endpoint;
    private final String nodeId;
    private final String networkId;
    private final String serverId;
    private final IdentityMode identityMode;
    private final String token;
    private final Duration requestTimeout;

    private final boolean sessionAuthority;
    private final boolean loginGate;
    private final boolean failClosed;
    private final boolean forwardChat;
    private final String chatPrefix;
    private final boolean reportLifecycle;

    private final boolean telemetryEnabled;
    private final int telemetryIntervalSeconds;

    private final boolean chatSendEnabled;
    private final boolean playerKickEnabled;
    private final boolean commandExecuteEnabled;
    private final boolean inventoryReadEnabled;
    private final boolean tpsReadEnabled;
    private final boolean permissionCheckEnabled;
    private final boolean placeholderResolveEnabled;
    private final boolean passwordResetEnabled;
    private final boolean passwordChangeEnabled;

    private final String authProvider;
    private final boolean forceLogoutOnline;

    public BridgeConfig(
            String endpoint,
            String nodeId,
            String networkId,
            String serverId,
            IdentityMode identityMode,
            String token,
            Duration requestTimeout,
            boolean sessionAuthority,
            boolean loginGate,
            boolean failClosed,
            boolean forwardChat,
            String chatPrefix,
            boolean reportLifecycle,
            boolean telemetryEnabled,
            int telemetryIntervalSeconds,
            boolean chatSendEnabled,
            boolean playerKickEnabled,
            boolean commandExecuteEnabled,
            boolean inventoryReadEnabled,
            boolean tpsReadEnabled,
            boolean permissionCheckEnabled,
            boolean placeholderResolveEnabled,
            boolean passwordResetEnabled,
            boolean passwordChangeEnabled,
            String authProvider,
            boolean forceLogoutOnline) {
        this.endpoint = nonEmpty(endpoint, "core.endpoint");
        this.nodeId = Protocol.localId(nodeId, "core.node-id");
        this.networkId = Protocol.localId(networkId, "core.network-id");
        this.serverId = Protocol.localId(serverId, "core.server-id");
        this.identityMode = Objects.requireNonNull(identityMode, "core.identity-mode");
        this.token = token == null ? "" : token.trim();
        this.requestTimeout = validateTimeout(requestTimeout);
        this.sessionAuthority = sessionAuthority;
        this.loginGate = loginGate;
        this.failClosed = failClosed;
        this.forwardChat = forwardChat;
        this.chatPrefix = chatPrefix == null ? "" : chatPrefix;
        this.reportLifecycle = reportLifecycle;
        this.telemetryEnabled = telemetryEnabled;
        if (telemetryIntervalSeconds < 5 || telemetryIntervalSeconds > 300) {
            throw new BridgeConfigException("telemetry.interval-seconds must be between 5 and 300");
        }
        this.telemetryIntervalSeconds = telemetryIntervalSeconds;
        this.chatSendEnabled = chatSendEnabled;
        this.playerKickEnabled = playerKickEnabled;
        this.commandExecuteEnabled = commandExecuteEnabled;
        this.inventoryReadEnabled = inventoryReadEnabled;
        this.tpsReadEnabled = tpsReadEnabled;
        this.permissionCheckEnabled = permissionCheckEnabled;
        this.placeholderResolveEnabled = placeholderResolveEnabled;
        this.passwordResetEnabled = passwordResetEnabled;
        this.passwordChangeEnabled = passwordChangeEnabled;
        this.authProvider = authProvider == null ? "none" : authProvider.trim().toLowerCase(java.util.Locale.ROOT);
        this.forceLogoutOnline = forceLogoutOnline;
    }

    private static String nonEmpty(String value, String key) {
        if (value == null || value.trim().isEmpty()) {
            throw new BridgeConfigException("Missing required config: " + key);
        }
        return value.trim();
    }

    private static Duration validateTimeout(Duration value) {
        Objects.requireNonNull(value, "core.request-timeout-ms");
        if (value.compareTo(Duration.ofMillis(100)) < 0 || value.compareTo(Duration.ofSeconds(30)) > 0) {
            throw new BridgeConfigException("core.request-timeout-ms must be between 100 and 30000");
        }
        return value;
    }

    public boolean hasToken() { return !token.isEmpty(); }
    public String endpoint() { return endpoint; }
    public String nodeId() { return nodeId; }
    public String networkId() { return networkId; }
    public String serverId() { return serverId; }
    public IdentityMode identityMode() { return identityMode; }
    public String token() { return token; }
    public Duration requestTimeout() { return requestTimeout; }

    public boolean sessionAuthority() { return sessionAuthority; }
    public boolean loginGate() { return loginGate; }
    public boolean failClosed() { return failClosed; }
    public boolean forwardChat() { return forwardChat; }
    public String chatPrefix() { return chatPrefix; }
    public boolean reportLifecycle() { return reportLifecycle; }

    public boolean telemetryEnabled() { return telemetryEnabled; }
    public int telemetryIntervalSeconds() { return telemetryIntervalSeconds; }

    public boolean chatSendEnabled() { return chatSendEnabled; }
    public boolean playerKickEnabled() { return playerKickEnabled; }
    public boolean commandExecuteEnabled() { return commandExecuteEnabled; }
    public boolean inventoryReadEnabled() { return inventoryReadEnabled; }
    public boolean tpsReadEnabled() { return tpsReadEnabled; }
    public boolean permissionCheckEnabled() { return permissionCheckEnabled; }
    public boolean placeholderResolveEnabled() { return placeholderResolveEnabled; }
    public boolean passwordResetEnabled() { return passwordResetEnabled; }
    public boolean passwordChangeEnabled() { return passwordChangeEnabled; }

    public String authProvider() { return authProvider; }
    public boolean forceLogoutOnline() { return forceLogoutOnline; }

    @Override
    public String toString() {
        return "BridgeConfig[endpoint=" + endpoint
                + ", nodeId=" + nodeId
                + ", networkId=" + networkId
                + ", serverId=" + serverId
                + ", identityMode=" + identityMode.wire()
                + ", tokenConfigured=" + hasToken()
                + ", sessionAuthority=" + sessionAuthority
                + ", loginGate=" + loginGate + "]";
    }
}
