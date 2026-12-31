package shitbotteam.ultra.minecraft.common;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/** Centralized plugin metadata loaded from Maven-filtered {@code minecraft-plugin.properties}. */
public final class PluginInfo {
    private static final String RESOURCE = "minecraft-plugin.properties";
    public static final String VERSION;
    public static final String MC_API_VERSION;

    static {
        Properties props = new Properties();
        try (InputStream in = PluginInfo.class.getResourceAsStream(RESOURCE)) {
            if (in != null) {
                props.load(in);
            }
        } catch (IOException ignored) {
            // Fall back to safe placeholders below.
        }
        VERSION = clean(props.getProperty("version"), "unknown");
        MC_API_VERSION = clean(props.getProperty("mc-api.version"), "unknown");
    }

    private PluginInfo() { }

    private static String clean(String value, String fallback) {
        if (value == null) return fallback;
        String trimmed = value.trim();
        if (trimmed.isEmpty() || trimmed.contains("${")) {
            return fallback;
        }
        return trimmed;
    }
}
