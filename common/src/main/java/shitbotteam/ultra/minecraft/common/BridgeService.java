package shitbotteam.ultra.minecraft.common;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import shitbotteam.ultra.minecraft.api.*;
import shitbotteam.ultra.minecraft.bridge.ClientOptions;

/**
 * Shared managed lifecycle wrapper around {@link BridgeClient} used by every platform plugin.
 *
 * <p>Handles config-driven capability registration, version compatibility advisories,
 * optional telemetry pushing, safe login gate fail-closed policy, and clean shutdown.</p>
 */
public final class BridgeService implements AutoCloseable {
    private static final CancellationToken TELEMETRY_TOKEN = new CancellationToken() {
        @Override public boolean isCancelled() { return false; }
        @Override public Duration remaining() { return Duration.ofSeconds(5); }
    };

    private final BridgeConfig config;
    private final HostCallbacks host;
    private final BridgeClient client;
    private final Set<String> registeredCapabilities;
    private final ScheduledExecutorService telemetryExecutor;
    private final ExecutorService lifecycleExecutor;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean serverReadySent = new AtomicBoolean();
    private final AtomicBoolean telemetryInFlight = new AtomicBoolean();
    private final AtomicReference<String> lastCompatNotice = new AtomicReference<String>("");
    private final AtomicReference<String> lastTerminalNotice = new AtomicReference<String>("");
    private final boolean tokenMissing;

    public BridgeService(BridgeConfig config, HostCallbacks host) {
        this.config = Objects.requireNonNull(config, "config");
        this.host = Objects.requireNonNull(host, "host");
        this.registeredCapabilities = new LinkedHashSet<String>();
        this.tokenMissing = !config.hasToken();

        if (tokenMissing) {
            this.client = null;
            this.telemetryExecutor = null;
            this.lifecycleExecutor = null;
            host.logWarn("尚未配置 core.token（或环境变量 SBU_NODE_TOKEN）。请编辑 plugins/ShitBotUltra/config.yml 后执行 /sbu reload 连接 Core。");
            return;
        }

        ClientOptions.Builder builder = BridgeClient.builder()
                .endpoint(config.endpoint())
                .node(config.nodeId())
                .network(config.networkId())
                .server(config.serverId())
                .identityMode(config.identityMode())
                .token(config.token())
                .requestTimeout(config.requestTimeout())
                .platform(sanitizeMeta(host.platformName(), "custom"))
                .adapterVersion(sanitizeMeta(host.pluginVersion(), "unknown"))
                .minecraftVersion(sanitizeMeta(host.minecraftVersion(), "unknown"))
                .snapshots(host::captureSnapshot)
                .onStatus(this::handleStatus);

        registerActions(builder);
        this.client = builder.buildClient();
        this.telemetryExecutor = config.telemetryEnabled()
                ? Executors.newSingleThreadScheduledExecutor(new DaemonThreadFactory("sbu-mc-telemetry"))
                : null;
        this.lifecycleExecutor = (config.sessionAuthority() && config.reportLifecycle())
                ? Executors.newSingleThreadExecutor(new DaemonThreadFactory("sbu-mc-lifecycle"))
                : null;
    }

    private void registerActions(ClientOptions.Builder builder) {
        if (config.chatSendEnabled() && host.supportsCapability(Capabilities.CHAT_SEND)) {
            builder.onChat(host::broadcast);
            registeredCapabilities.add(Capabilities.CHAT_SEND);
        }
        if (config.playerKickEnabled() && host.supportsCapability(Capabilities.PLAYER_KICK)) {
            builder.onKick(host::kick);
            registeredCapabilities.add(Capabilities.PLAYER_KICK);
        }
        if (config.commandExecuteEnabled() && host.supportsCapability(Capabilities.COMMAND_EXECUTE)) {
            builder.onCommand(host::executeCommand);
            registeredCapabilities.add(Capabilities.COMMAND_EXECUTE);
        }
        if (config.inventoryReadEnabled() && host.supportsCapability(Capabilities.INVENTORY_READ)) {
            builder.onInventory(host::readInventory);
            registeredCapabilities.add(Capabilities.INVENTORY_READ);
        }
        if (config.tpsReadEnabled() && host.supportsCapability(Capabilities.TPS_READ)) {
            builder.onPerformance(host::readPerformance);
            registeredCapabilities.add(Capabilities.TPS_READ);
        }
        if (config.permissionCheckEnabled() && host.supportsCapability(Capabilities.PERMISSION_CHECK)) {
            builder.onPermissionCheck(host::checkPermission);
            registeredCapabilities.add(Capabilities.PERMISSION_CHECK);
        }
        if (config.placeholderResolveEnabled() && host.supportsCapability(Capabilities.PLACEHOLDER_RESOLVE)) {
            builder.onPlaceholderResolve(host::resolvePlaceholder);
            registeredCapabilities.add(Capabilities.PLACEHOLDER_RESOLVE);
        }

        AuthProvider auth = host.authProvider();
        boolean authReady = auth != null && auth.isAvailable();
        if (config.passwordResetEnabled() && authReady) {
            final boolean forceLogout = config.forceLogoutOnline();
            builder.onPasswordReset((req, cancel) -> auth.resetPassword(req, cancel, forceLogout));
            registeredCapabilities.add(Capabilities.PASSWORD_RESET);
        } else if (config.passwordResetEnabled()) {
            host.logWarn("actions.password-reset 已开启，但当前未检测到可用的认证插件适配器（如 AuthMe），暂不向 Core 声明 password.reset。");
        }
        if (config.passwordChangeEnabled() && authReady) {
            builder.onPasswordChange(auth::changePassword);
            registeredCapabilities.add(Capabilities.PASSWORD_CHANGE);
        } else if (config.passwordChangeEnabled()) {
            host.logWarn("actions.password-change 已开启，但当前未检测到可用的认证插件适配器（如 AuthMe），暂不向 Core 声明 password.change。");
        }
    }

    public void start() {
        if (closed.get() || client == null) {
            return;
        }
        host.logInfo("正在连接 ShitBotUltra Core (" + config.endpoint()
                + ", node=" + config.nodeId()
                + ", network=" + config.networkId()
                + ", server=" + config.serverId()
                + ", mode=" + config.identityMode().wire()
                + ", MC API=" + Protocol.API_VERSION
                + ", caps=" + registeredCapabilities + ")");
        client.start().whenComplete((status, error) -> {
            if (error != null) {
                Throwable cause = unwrap(error);
                if (cause instanceof BridgeException) {
                    BridgeException be = (BridgeException) cause;
                    if (be.incompatibleVersion()) {
                        logTerminalOnce("INCOMPAT", CoreVersionAdvice.formatIncompatible(client.status()));
                    } else if (!"CLIENT_CLOSED".equals(be.code())) {
                        logTerminalOnce(be.code(), "Core 连接失败 (" + be.code() + "): " + be.getMessage());
                    }
                }
                return;
            }
            if (config.reportLifecycle() && serverReadySent.compareAndSet(false, true)) {
                client.serverReady().whenComplete((ignored, err) -> {
                    if (err != null) {
                        host.logWarn("上报 server.ready 未确认，Core 将在下一次就绪周期继续识别连接状态。");
                    }
                });
            }
        });

        if (telemetryExecutor != null) {
            long period = config.telemetryIntervalSeconds();
            telemetryExecutor.scheduleAtFixedRate(this::pushTelemetryTick, period, period, TimeUnit.SECONDS);
        }
    }

    private void handleStatus(ConnectionStatus status) {
        if (status == null) return;
        if (CoreVersionAdvice.isIncompatibleFailure(status)) {
            logTerminalOnce("INCOMPAT", CoreVersionAdvice.formatIncompatible(status));
            return;
        }
        if (status.state() == ConnectionState.FAILED) {
            String msg = "Core 连接永久失败 (" + status.errorCode() + ")"
                    + (status.errorMessage().isEmpty() ? "" : ": " + status.errorMessage());
            logTerminalOnce(status.errorCode(), msg);
            return;
        }
        if (status.state() == ConnectionState.READY) {
            lastTerminalNotice.set("");
            host.logInfo(CoreVersionAdvice.formatReady(status));
            CompatibilityInfo compat = status.compatibility();
            if (compat.needsUpdate() && !compat.updateRequired()) {
                String key = compat.status().wire() + ":" + compat.latestMcApiVersion() + ":" + compat.message();
                String prev = lastCompatNotice.getAndSet(key);
                if (!key.equals(prev)) {
                    host.logWarn(CoreVersionAdvice.formatOutdated(compat));
                }
            }
            return;
        }
        if (status.state() == ConnectionState.BACKOFF) {
            host.logWarn("与 Core 的连接断开，将在退避后重连 (attempt=" + status.attempt()
                    + ", code=" + status.errorCode() + ")");
        }
    }

    private void logTerminalOnce(String key, String message) {
        String prev = lastTerminalNotice.getAndSet(key);
        if (!key.equals(prev)) {
            host.logError(message);
        }
    }

    private void pushTelemetryTick() {
        if (closed.get() || client == null || !client.isReady()) {
            return;
        }
        if (!telemetryInFlight.compareAndSet(false, true)) {
            return;
        }
        try {
            host.readPerformance(TELEMETRY_TOKEN).whenComplete((perf, error) -> {
                try {
                    if (error != null || perf == null || closed.get() || !client.isReady()) {
                        return;
                    }
                    client.telemetry(perf).whenComplete((ignored, sendErr) -> {
                        // Telemetry is best-effort; skip noisy logging on transient drops.
                    });
                } finally {
                    telemetryInFlight.set(false);
                }
            });
        } catch (Throwable ignored) {
            telemetryInFlight.set(false);
        }
    }

    public BridgeConfig config() { return config; }
    public Optional<BridgeClient> client() { return Optional.ofNullable(client); }
    public boolean isReady() { return client != null && client.isReady(); }
    public Set<String> registeredCapabilities() { return Collections.unmodifiableSet(registeredCapabilities); }

    public Player makePlayer(String name, UUID uuid) {
        IdentityMode mode = config.identityMode();
        if (mode == IdentityMode.OFFLINE) {
            return Player.offline(name);
        }
        if (uuid == null) {
            throw new IllegalArgumentException("UUID is required for identity mode " + mode.wire());
        }
        return mode == IdentityMode.ONLINE ? Player.online(name, uuid) : Player.forwarded(name, uuid);
    }

    public CompletableFuture<LoginDecision> authorizeLogin(String name, UUID uuid) {
        if (!config.loginGate()) {
            return CompletableFuture.completedFuture(new LoginDecision(true, "", "", null));
        }
        if (client == null || !client.isReady()) {
            return CompletableFuture.completedFuture(fallbackLoginDecision(
                    tokenMissing ? "节点尚未配置 Core Token，暂时拒绝登录" : "Core 暂不可用，请稍后重试"));
        }
        Player player;
        try {
            player = makePlayer(name, uuid);
        } catch (IllegalArgumentException invalid) {
            return CompletableFuture.completedFuture(new LoginDecision(false, "玩家身份数据无效", "", null));
        }
        return client.authorize(player, config.requestTimeout()).handle((decision, error) -> {
            if (error != null || decision == null) {
                return fallbackLoginDecision("Core 暂不可用，请稍后重试");
            }
            return decision;
        });
    }

    private LoginDecision fallbackLoginDecision(String denyReason) {
        if (config.failClosed()) {
            return new LoginDecision(false, denyReason, "", null);
        }
        return new LoginDecision(true, "", "", null);
    }

    public void playerJoined(String name, UUID uuid) {
        if (!config.sessionAuthority() || !config.reportLifecycle() || client == null || closed.get()) return;
        dispatchLifecycle(() -> {
            try {
                client.joined(makePlayer(name, uuid)).whenComplete((ignored, err) -> {
                    if (err != null) host.logWarn("上报玩家加入事件未确认: " + name);
                });
            } catch (RuntimeException invalid) {
                host.logWarn("跳过无效玩家加入事件: " + name);
            }
        });
    }

    public void playerLeft(String name, UUID uuid) {
        if (!config.sessionAuthority() || !config.reportLifecycle() || client == null || closed.get()) return;
        dispatchLifecycle(() -> {
            try {
                client.left(makePlayer(name, uuid)).whenComplete((ignored, err) -> {
                    if (err != null) host.logWarn("上报玩家离开事件未确认: " + name);
                });
            } catch (RuntimeException invalid) {
                host.logWarn("跳过无效玩家离开事件: " + name);
            }
        });
    }

    private void dispatchLifecycle(Runnable task) {
        if (lifecycleExecutor != null) {
            try {
                lifecycleExecutor.execute(task);
                return;
            } catch (java.util.concurrent.RejectedExecutionException ignored) {
                // Closing; skip late lifecycle event.
                return;
            }
        }
        task.run();
    }

    public void playerChat(String name, UUID uuid, String text) {
        if (!config.forwardChat() || client == null || !client.isReady()) return;
        String filtered = TextFormat.applyChatPrefix(text, config.chatPrefix());
        if (filtered == null) return;
        try {
            client.chat(makePlayer(name, uuid), filtered).whenComplete((ignored, err) -> {
                // Avoid spamming logs for transient chat drops.
            });
        } catch (RuntimeException ignored) {
            // Skip malformed chat payload safely.
        }
    }

    public void reportInventorySnapshot(InventorySnapshot snapshot) {
        if (snapshot == null || client == null || !client.isReady()) return;
        client.inventory(snapshot).whenComplete((ignored, err) -> {
            // Best-effort snapshot reporting.
        });
    }

    public String describeStatus() {
        if (tokenMissing) {
            return "未配置 Token (请在 config.yml 填写 core.token 或设置 SBU_NODE_TOKEN 后 /sbu reload)";
        }
        if (client == null) {
            return "未初始化";
        }
        ConnectionStatus status = client.status();
        CompatibilityInfo compat = status.compatibility();
        StringBuilder sb = new StringBuilder();
        sb.append("状态=").append(status.state())
                .append(" | 节点=").append(config.nodeId())
                .append(" | 群组=").append(config.networkId())
                .append(" | 子服=").append(config.serverId())
                .append(" | 模式=").append(config.identityMode().wire())
                .append(" | MC API=").append(Protocol.API_VERSION)
                .append(" | 兼容性=").append(CoreVersionAdvice.compatibilityBadge(compat));
        if (!compat.coreVersion().isEmpty()) {
            sb.append(" | Core=").append(compat.coreVersion());
        }
        if (!status.errorCode().isEmpty()) {
            sb.append(" | 错误=").append(status.errorCode());
        }
        if (!status.errorMessage().isEmpty()) {
            sb.append(" (").append(status.errorMessage()).append(')');
        }
        sb.append(" | 能力=").append(registeredCapabilities);
        return sb.toString();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        if (telemetryExecutor != null) {
            telemetryExecutor.shutdownNow();
        }
        if (lifecycleExecutor != null) {
            lifecycleExecutor.shutdownNow();
        }
        if (client != null) {
            client.close();
        }
    }

    private static String sanitizeMeta(String raw, String fallback) {
        String cleaned = TextFormat.singleLine(raw, 64);
        return cleaned.isEmpty() ? fallback : cleaned;
    }

    private static Throwable unwrap(Throwable err) {
        Throwable cur = err;
        for (int i = 0; i < 16 && cur.getCause() != null
                && (cur instanceof java.util.concurrent.CompletionException
                || cur instanceof java.util.concurrent.ExecutionException); i++) {
            cur = cur.getCause();
        }
        return cur;
    }

    private static final class DaemonThreadFactory implements ThreadFactory {
        private final String name;
        DaemonThreadFactory(String name) { this.name = name; }
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        }
    }
}
