package shitbotteam.ultra.minecraft.common;

import java.util.concurrent.CompletionStage;
import shitbotteam.ultra.minecraft.api.CancellationToken;
import shitbotteam.ultra.minecraft.api.PasswordChangeRequest;
import shitbotteam.ultra.minecraft.api.PasswordOperationResult;
import shitbotteam.ultra.minecraft.api.PasswordResetRequest;

/**
 * Pluggable authentication plugin contract (e.g. AuthMe, nLogin, LibreLogin).
 *
 * <p>Implementations MUST call the auth plugin's native Java API directly and MUST NEVER
 * pass plaintext passwords through console commands, chat messages, or log output.</p>
 */
public interface AuthProvider {
    /** Short identifier reported back to Core, e.g. {@code "AuthMe"}. */
    String id();

    /** Returns true only when the underlying auth plugin is installed, enabled, and wired. */
    boolean isAvailable();

    CompletionStage<PasswordOperationResult> resetPassword(
            PasswordResetRequest request,
            CancellationToken cancellation,
            boolean forceLogoutOnline);

    CompletionStage<PasswordOperationResult> changePassword(
            PasswordChangeRequest request,
            CancellationToken cancellation);
}
