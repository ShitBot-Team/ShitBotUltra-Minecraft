package shitbotteam.ultra.minecraft.common;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import shitbotteam.ultra.minecraft.api.IdentityMode;

/**
 * Zero-dependency safe YAML configuration loader for ShitBotUltra's flat 2-level schema.
 * Rejects tabs, duplicate sections/keys, anchors/aliases/tags, deep nesting, and oversized files.
 */
public final class SimpleYamlConfig {
    private static final long MAX_CONFIG_BYTES = 512L * 1024L;
    private static final int MAX_LINES = 4096;
    private static final String TOKEN_ENV = "SBU_NODE_TOKEN";

    private SimpleYamlConfig() { }

    public static Path ensureDefaultConfig(Path dataDir, ClassLoader resourceLoader) throws IOException {
        Files.createDirectories(dataDir);
        Path configFile = dataDir.resolve("config.yml");
        if (Files.exists(configFile)) {
            return configFile;
        }
        try (InputStream in = resourceLoader.getResourceAsStream("config.yml")) {
            if (in == null) {
                throw new IOException("Bundled default config.yml resource not found");
            }
            Files.copy(in, configFile);
        }
        return configFile;
    }

    public static BridgeConfig load(Path configFile) throws IOException {
        if (!Files.exists(configFile)) {
            throw new BridgeConfigException("Config file does not exist: " + configFile);
        }
        long size = Files.size(configFile);
        if (size <= 0L || size > MAX_CONFIG_BYTES) {
            throw new BridgeConfigException("Config file must be between 1 byte and 512 KiB");
        }
        String text = new String(Files.readAllBytes(configFile), StandardCharsets.UTF_8);
        return parse(text, System.getenv(TOKEN_ENV));
    }

    public static BridgeConfig parse(String yamlText, String envTokenFallback) {
        if (yamlText == null) {
            throw new BridgeConfigException("config.yml content is missing");
        }
        Map<String, Map<String, String>> root = parseTwoLevelYaml(yamlText);
        Map<String, String> core = section(root, "core");
        Map<String, String> roles = section(root, "roles");
        Map<String, String> telemetry = section(root, "telemetry");
        Map<String, String> actions = section(root, "actions");
        Map<String, String> auth = section(root, "auth");

        String token = string(core, "token", "").trim();
        if (token.isEmpty() && envTokenFallback != null) {
            token = envTokenFallback.trim();
        }
        if (!token.isEmpty() && (token.length() < 32 || token.length() > 4096)) {
            throw new BridgeConfigException("core.token must be 32-4096 printable ASCII characters without whitespace");
        }
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c < 0x21 || c > 0x7e) {
                throw new BridgeConfigException("core.token must contain only printable ASCII characters without whitespace");
            }
        }

        String rawMode = string(core, "identity-mode", "offline").trim().toLowerCase(Locale.ROOT);
        IdentityMode mode;
        try {
            mode = IdentityMode.fromWire(rawMode);
        } catch (IllegalArgumentException ex) {
            throw new BridgeConfigException("core.identity-mode must be online, forwarded, or offline");
        }

        long timeoutMs = integer(core, "request-timeout-ms", 3000L);
        int telemetryInterval = (int) integer(telemetry, "interval-seconds", 15L);

        try {
            return new BridgeConfig(
                    string(core, "endpoint", "ws://127.0.0.1:17880/bridge/v1"),
                    string(core, "node-id", "survival"),
                    string(core, "network-id", "main"),
                    string(core, "server-id", "survival"),
                    mode,
                    token,
                    Duration.ofMillis(timeoutMs),
                    bool(roles, "session-authority", true),
                    bool(roles, "login-gate", true),
                    bool(roles, "fail-closed", true),
                    bool(roles, "forward-chat", true),
                    string(roles, "chat-prefix", ""),
                    bool(roles, "report-lifecycle", true),
                    bool(telemetry, "enabled", true),
                    telemetryInterval,
                    bool(actions, "chat-send", true),
                    bool(actions, "player-kick", true),
                    bool(actions, "command-execute", true),
                    bool(actions, "inventory-read", true),
                    bool(actions, "tps-read", true),
                    bool(actions, "permission-check", true),
                    bool(actions, "placeholder-resolve", true),
                    bool(actions, "password-reset", false),
                    bool(actions, "password-change", false),
                    string(auth, "provider", "authme"),
                    bool(auth, "force-logout-online", true));
        } catch (IllegalArgumentException ex) {
            throw new BridgeConfigException(ex.getMessage(), ex);
        }
    }

    static Map<String, Map<String, String>> parseTwoLevelYaml(String raw) {
        String text = raw;
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        if (text.length() > MAX_CONFIG_BYTES) {
            throw new BridgeConfigException("Config file exceeds 512 KiB limit");
        }
        String[] lines = text.split("\\r\\n|\\n|\\r", -1);
        if (lines.length > MAX_LINES) {
            throw new BridgeConfigException("Config file has too many lines");
        }

        Map<String, Map<String, String>> root = new LinkedHashMap<String, Map<String, String>>();
        Map<String, String> currentSection = null;
        String currentSectionName = null;
        int sectionIndent = -1;

        for (int i = 0; i < lines.length; i++) {
            int lineNo = i + 1;
            String line = lines[i];
            int indent = 0;
            while (indent < line.length()) {
                char c = line.charAt(indent);
                if (c == ' ') {
                    indent++;
                } else if (c == '\t') {
                    throw new BridgeConfigException("Tabs are not allowed for indentation at line " + lineNo);
                } else {
                    break;
                }
            }
            if (indent >= line.length()) continue;
            if (line.charAt(indent) == '#') continue;

            String body = stripInlineComment(line.substring(indent), lineNo).trim();
            if (body.isEmpty()) continue;

            int colon = findMappingColon(body);
            if (colon <= 0) {
                throw new BridgeConfigException("Invalid YAML entry at line " + lineNo);
            }
            String key = body.substring(0, colon).trim();
            if (key.isEmpty() || key.indexOf('&') >= 0 || key.indexOf('*') >= 0 || key.indexOf('!') >= 0) {
                throw new BridgeConfigException("Invalid YAML key at line " + lineNo);
            }
            String rawValue = body.substring(colon + 1).trim();

            if (indent == 0) {
                if (!rawValue.isEmpty()) {
                    throw new BridgeConfigException("Top-level key '" + key + "' must start a section at line " + lineNo);
                }
                if (root.containsKey(key)) {
                    throw new BridgeConfigException("Duplicate YAML section '" + key + "' at line " + lineNo);
                }
                currentSection = new LinkedHashMap<String, String>();
                currentSectionName = key;
                sectionIndent = -1;
                root.put(key, currentSection);
                continue;
            }

            if (currentSection == null) {
                throw new BridgeConfigException("Unexpected indented key '" + key + "' at line " + lineNo);
            }
            if (sectionIndent == -1) {
                sectionIndent = indent;
            } else if (indent != sectionIndent) {
                throw new BridgeConfigException("Inconsistent indentation in section '" + currentSectionName + "' at line " + lineNo);
            }
            if (currentSection.containsKey(key)) {
                throw new BridgeConfigException("Duplicate config key '" + currentSectionName + "." + key + "' at line " + lineNo);
            }
            String value = parseScalar(rawValue, lineNo);
            currentSection.put(key, value);
        }

        if (root.isEmpty()) {
            throw new BridgeConfigException("config.yml root must be a YAML mapping");
        }
        return root;
    }

    private static String stripInlineComment(String segment, int lineNo) {
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < segment.length(); i++) {
            char c = segment.charAt(i);
            if (inDouble) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inDouble = false;
                }
            } else if (inSingle) {
                if (c == '\'') {
                    if (i + 1 < segment.length() && segment.charAt(i + 1) == '\'') {
                        i++;
                    } else {
                        inSingle = false;
                    }
                }
            } else {
                if (c == '"') {
                    inDouble = true;
                } else if (c == '\'') {
                    inSingle = true;
                } else if (c == '#' && i > 0 && (segment.charAt(i - 1) == ' ' || segment.charAt(i - 1) == '\t')) {
                    return segment.substring(0, i);
                }
            }
        }
        if (inSingle || inDouble) {
            throw new BridgeConfigException("Unclosed quote at line " + lineNo);
        }
        return segment;
    }

    private static int findMappingColon(String body) {
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (inDouble) {
                if (c == '\\') i++;
                else if (c == '"') inDouble = false;
            } else if (inSingle) {
                if (c == '\'') {
                    if (i + 1 < body.length() && body.charAt(i + 1) == '\'') i++;
                    else inSingle = false;
                }
            } else {
                if (c == '"') inDouble = true;
                else if (c == '\'') inSingle = true;
                else if (c == ':' && (i + 1 == body.length() || body.charAt(i + 1) == ' ' || body.charAt(i + 1) == '\t')) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static String parseScalar(String rawValue, int lineNo) {
        if (rawValue.isEmpty() || "null".equalsIgnoreCase(rawValue) || "~".equals(rawValue)) {
            return "";
        }
        char first = rawValue.charAt(0);
        if (first == '&' || first == '*' || first == '!' || first == '{' || first == '[') {
            throw new BridgeConfigException("Unsupported YAML syntax at line " + lineNo);
        }
        if (first == '"') {
            return parseDoubleQuoted(rawValue, lineNo);
        }
        if (first == '\'') {
            return parseSingleQuoted(rawValue, lineNo);
        }
        return rawValue;
    }

    private static String parseDoubleQuoted(String raw, int lineNo) {
        StringBuilder sb = new StringBuilder(raw.length());
        int i = 1;
        while (i < raw.length()) {
            char c = raw.charAt(i++);
            if (c == '"') {
                if (i != raw.length()) {
                    throw new BridgeConfigException("Unexpected trailing text after quoted value at line " + lineNo);
                }
                return sb.toString();
            }
            if (c == '\\') {
                if (i >= raw.length()) {
                    throw new BridgeConfigException("Invalid escape sequence at line " + lineNo);
                }
                char esc = raw.charAt(i++);
                switch (esc) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    default:
                        throw new BridgeConfigException("Unsupported escape '\\" + esc + "' at line " + lineNo);
                }
            } else {
                sb.append(c);
            }
        }
        throw new BridgeConfigException("Unclosed double-quoted value at line " + lineNo);
    }

    private static String parseSingleQuoted(String raw, int lineNo) {
        StringBuilder sb = new StringBuilder(raw.length());
        int i = 1;
        while (i < raw.length()) {
            char c = raw.charAt(i++);
            if (c == '\'') {
                if (i < raw.length() && raw.charAt(i) == '\'') {
                    sb.append('\'');
                    i++;
                } else {
                    if (i != raw.length()) {
                        throw new BridgeConfigException("Unexpected trailing text after quoted value at line " + lineNo);
                    }
                    return sb.toString();
                }
            } else {
                sb.append(c);
            }
        }
        throw new BridgeConfigException("Unclosed single-quoted value at line " + lineNo);
    }

    private static Map<String, String> section(Map<String, Map<String, String>> root, String key) {
        Map<String, String> val = root.get(key);
        return val == null ? Collections.<String, String>emptyMap() : val;
    }

    private static String string(Map<String, String> map, String key, String fallback) {
        String val = map.get(key);
        return val == null ? fallback : val;
    }

    private static boolean bool(Map<String, String> map, String key, boolean fallback) {
        String val = map.get(key);
        if (val == null) return fallback;
        String s = val.trim().toLowerCase(Locale.ROOT);
        if ("true".equals(s)) return true;
        if ("false".equals(s)) return false;
        throw new BridgeConfigException("Config key '" + key + "' must be a boolean");
    }

    private static long integer(Map<String, String> map, String key, long fallback) {
        String val = map.get(key);
        if (val == null) return fallback;
        try {
            return Long.parseLong(val.trim());
        } catch (NumberFormatException ex) {
            throw new BridgeConfigException("Config key '" + key + "' must be an integer");
        }
    }
}
