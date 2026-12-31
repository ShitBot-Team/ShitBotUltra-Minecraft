package shitbotteam.ultra.minecraft.velocity;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import shitbotteam.ultra.minecraft.api.Capabilities;

import static org.junit.jupiter.api.Assertions.*;

final class VelocityDescriptorTest {
    @Test
    void velocityPluginJsonIsFilteredAndMatchesCapabilities() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("velocity-plugin.json")) {
            assertNotNull(in, "velocity-plugin.json must be present on classpath");
            JsonObject obj = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("shitbotultra", obj.get("id").getAsString());
            String ver = obj.get("version").getAsString();
            assertFalse(ver.isEmpty() || ver.contains("${"), "version must be Maven-filtered: " + ver);
            assertEquals(ShitBotUltraVelocity.class.getName(), obj.get("main").getAsString());
        }

        ShitBotUltraVelocity plugin = new ShitBotUltraVelocity(null, null, null);
        assertEquals("velocity", plugin.platformName());
        assertTrue(plugin.supportsCapability(Capabilities.CHAT_SEND));
        assertTrue(plugin.supportsCapability(Capabilities.TPS_READ));
        assertTrue(plugin.supportsCapability(Capabilities.PERMISSION_CHECK));
        assertFalse(plugin.supportsCapability(Capabilities.INVENTORY_READ));
        assertFalse(plugin.supportsCapability(Capabilities.PLACEHOLDER_RESOLVE));
    }
}
