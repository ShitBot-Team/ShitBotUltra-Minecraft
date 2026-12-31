package shitbotteam.ultra.minecraft.bukkit.auth;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import shitbotteam.ultra.minecraft.api.ActionRejectedException;
import shitbotteam.ultra.minecraft.api.CancellationToken;
import shitbotteam.ultra.minecraft.api.PasswordChangeRequest;
import shitbotteam.ultra.minecraft.api.PasswordOperationResult;
import shitbotteam.ultra.minecraft.api.PasswordResetRequest;
import shitbotteam.ultra.minecraft.common.AuthProvider;

/**
 * AuthMe integration slot ready for wiring to Core password reset / password change.
 *
 * <p>How to finish wiring AuthMe:
 * <ol>
 *   <li>Add AuthMe JAR (e.g. {@code libs/AuthMe.jar}) as a {@code provided}/{@code system} dependency in {@code bukkit/pom.xml}.</li>
 *   <li>Implement {@code applyPassword(...)} using {@code AuthMeApi.getInstance()}:
 *       {@code isRegistered(name)} -> {@code changePassword(name, password)} ->
 *       optional {@code forceLogout(onlinePlayer)} when {@code requireForceChange && forceLogoutOnline}.</li>
 *   <li>Set {@link #WIRED} to {@code true} and enable {@code actions.password-reset} / {@code actions.password-change} in {@code config.yml}.</li>
 * </ol>
 * Never log plaintext passwords or dispatch them via console commands.</p>
 */
public final class AuthMeHook implements AuthProvider {
    private static final boolean WIRED = false;

    @Override
    public String id() {
        return "AuthMe";
    }

    @Override
    public boolean isAvailable() {
        if (!WIRED) return false;
        Plugin plugin = Bukkit.getPluginManager().getPlugin("AuthMe");
        return plugin != null && plugin.isEnabled();
    }

    public boolean isPluginPresent() {
        Plugin plugin = Bukkit.getPluginManager().getPlugin("AuthMe");
        return plugin != null && plugin.isEnabled();
    }

    @Override
    public CompletionStage<PasswordOperationResult> resetPassword(
            PasswordResetRequest request,
            CancellationToken cancellation,
            boolean forceLogoutOnline) {
        return notWired();
    }

    @Override
    public CompletionStage<PasswordOperationResult> changePassword(
            PasswordChangeRequest request,
            CancellationToken cancellation) {
        return notWired();
    }

    private static CompletableFuture<PasswordOperationResult> notWired() {
        CompletableFuture<PasswordOperationResult> future = new CompletableFuture<PasswordOperationResult>();
        future.completeExceptionally(new ActionRejectedException(
                "UNSUPPORTED_CAPABILITY", "AuthMe API hook is not wired yet"));
        return future;
    }
}
