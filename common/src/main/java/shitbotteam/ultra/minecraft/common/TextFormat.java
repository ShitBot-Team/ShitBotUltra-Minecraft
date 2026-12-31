package shitbotteam.ultra.minecraft.common;

/** Small safe text utilities shared across platforms. */
public final class TextFormat {
    private TextFormat() { }

    public static String stripLegacyColors(String input) {
        if (input == null || input.isEmpty()) return "";
        return input.replaceAll("(?i)[§&][0-9A-FK-ORX]", "").trim();
    }

    public static String singleLine(String input, int maxChars) {
        if (input == null || input.isEmpty()) return "";
        String cleaned = input.replace('\r', ' ').replace('\n', ' ').replace('\0', ' ').trim();
        if (cleaned.length() <= maxChars) return cleaned;
        return cleaned.substring(0, Math.max(0, maxChars - 3)) + "...";
    }

    public static String applyChatPrefix(String text, String prefix) {
        if (text == null || text.isEmpty()) return null;
        if (prefix == null || prefix.isEmpty()) return text;
        if (!text.startsWith(prefix)) return null;
        String stripped = text.substring(prefix.length());
        return stripped.trim().isEmpty() ? null : stripped;
    }

    public static String normalizeServerLabel(String value, String fallback) {
        String cleaned = singleLine(stripLegacyColors(value), 64);
        return cleaned.isEmpty() ? fallback : cleaned;
    }
}
