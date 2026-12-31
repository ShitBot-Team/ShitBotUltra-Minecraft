package shitbotteam.ultra.minecraft.common;

/** Raised when config.yml is missing required fields or contains invalid values. */
public final class BridgeConfigException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public BridgeConfigException(String message) {
        super(message);
    }

    public BridgeConfigException(String message, Throwable cause) {
        super(message, cause);
    }
}
