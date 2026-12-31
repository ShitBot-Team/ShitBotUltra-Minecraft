package shitbotteam.ultra.minecraft.nukkit;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class NukkitDescriptorTest {
    @Test
    void pluginYmlIsFilteredAndReferencesMainClass() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("plugin.yml")) {
            assertNotNull(in, "plugin.yml must be present on classpath");
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(text.contains("name: ShitBotUltra"));
            assertTrue(text.contains("main: " + ShitBotUltraNukkit.class.getName()));
            assertFalse(text.contains("${project.version}"), "plugin.yml version must be Maven-filtered");
        }
    }
}
