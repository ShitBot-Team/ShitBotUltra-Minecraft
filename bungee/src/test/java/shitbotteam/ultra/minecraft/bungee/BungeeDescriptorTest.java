package shitbotteam.ultra.minecraft.bungee;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class BungeeDescriptorTest {
    @Test
    void bungeeYmlIsFilteredAndReferencesMainClass() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("bungee.yml")) {
            assertNotNull(in, "bungee.yml must be present on classpath");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            String text = new String(out.toByteArray(), StandardCharsets.UTF_8);
            assertTrue(text.contains("name: ShitBotUltra"));
            assertTrue(text.contains("main: " + ShitBotUltraBungee.class.getName()));
            assertFalse(text.contains("${project.version}"), "bungee.yml version must be Maven-filtered");
        }
    }
}
