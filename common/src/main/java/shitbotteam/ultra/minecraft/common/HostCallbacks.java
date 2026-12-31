package shitbotteam.ultra.minecraft.common;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import shitbotteam.ultra.minecraft.api.*;

/** Platform implementation callbacks consumed by {@link BridgeService}. */
public interface HostCallbacks {
    String platformName();
    String pluginVersion();
    String minecraftVersion();

    boolean supportsCapability(String capability);
    void captureSnapshot(SnapshotSink sink);

    CompletionStage<Void> broadcast(GameBroadcast message, CancellationToken cancellation);
    CompletionStage<Void> kick(GameKick kick, CancellationToken cancellation);
    CompletionStage<Void> executeCommand(GameCommand command, CancellationToken cancellation);
    CompletionStage<ServerPerformance> readPerformance(CancellationToken cancellation);

    default CompletionStage<InventorySnapshot> readInventory(Player player, CancellationToken cancellation) {
        return rejected("UNSUPPORTED_CAPABILITY", "Inventory read is not supported on " + platformName());
    }

    default CompletionStage<PermissionCheckResult> checkPermission(PermissionCheckRequest request, CancellationToken cancellation) {
        return rejected("UNSUPPORTED_CAPABILITY", "Permission check is not supported on " + platformName());
    }

    default CompletionStage<PlaceholderResolveResult> resolvePlaceholder(PlaceholderResolveRequest request, CancellationToken cancellation) {
        return rejected("UNSUPPORTED_CAPABILITY", "Placeholder resolve is not supported on " + platformName());
    }

    default AuthProvider authProvider() {
        return null;
    }

    void logInfo(String message);
    void logWarn(String message);
    void logError(String message);

    static <T> CompletableFuture<T> rejected(String code, String message) {
        CompletableFuture<T> future = new CompletableFuture<T>();
        future.completeExceptionally(new ActionRejectedException(code, message));
        return future;
    }
}
