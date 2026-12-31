package shitbotteam.ultra.minecraft.bukkit;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import shitbotteam.ultra.minecraft.api.InventorySnapshot;
import shitbotteam.ultra.minecraft.bukkit.auth.AuthMeHook;

import static org.junit.jupiter.api.Assertions.*;

final class BukkitCompatTest {
    @SuppressWarnings("unused")
    public static final class GlobalSchedulerSim {
        public void execute(Plugin plugin, Runnable task) { }
    }

    @SuppressWarnings("unused")
    public static final class LegacyRegionSchedulerSim {
        public void execute(Plugin plugin, Entity entity, Runnable task) { }
    }

    @SuppressWarnings("unused")
    public static final class EntitySchedulerSim {
        public boolean execute(Plugin plugin, Runnable task, Runnable retired, long delay) { return true; }
    }

    @Test
    void extractPlayersAndCountSupportLegacyArrayAndModernCollection() {
        assertTrue(BukkitCompat.extractPlayers(null).isEmpty());
        assertTrue(BukkitCompat.extractPlayers(Collections.emptyList()).isEmpty());
        assertTrue(BukkitCompat.extractPlayers(new Player[0]).isEmpty());

        assertEquals(0, BukkitCompat.countPlayers(null));
        assertEquals(0, BukkitCompat.countPlayers(Collections.emptyList()));
        assertEquals(2, BukkitCompat.countPlayers(new Object[]{"a", "b"}));
        assertEquals(3, BukkitCompat.countPlayers(Arrays.asList("a", "b", "c")));

        List<Player> fromArray = BukkitCompat.extractPlayers(new Object[]{"not-a-player", null});
        assertTrue(fromArray.isEmpty());

        List<Player> fromCollection = BukkitCompat.extractPlayers(Arrays.asList("not-a-player", null));
        assertTrue(fromCollection.isEmpty());

        assertNull(BukkitCompat.findExactInRaw(null, "Steve"));
        assertNull(BukkitCompat.findExactInRaw(new Object[]{"not-a-player", null}, "Steve"));
    }

    @Test
    void materialIdCacheAndEdgeCasesStaySafe() {
        assertEquals("minecraft:air", BukkitCompat.materialId(null));
        String first = BukkitCompat.materialId(Material.STONE);
        String second = BukkitCompat.materialId(Material.STONE);
        assertEquals("minecraft:stone", first);
        assertSame(first, second);

        assertEquals(0, BukkitCompat.itemDamage(null, null));
        assertFalse(BukkitCompat.isUnbreakable(null));
        assertEquals(0.0, BukkitCompat.readHealth(null));
        assertNull(BukkitCompat.getOfflinePlayerIfCached(null));

        AuthMeHook hook = new AuthMeHook();
        assertEquals("AuthMe", hook.id());
        assertFalse(hook.isAvailable());
    }

    @Test
    void inventoryReaderSerializesRawDataWithoutTouchingBukkit() {
        BukkitInventoryReader.RawItem sword = new BukkitInventoryReader.RawItem(
                0, Material.DIAMOND_SWORD, 1, 5, true, "§6Excalibur", true);
        BukkitInventoryReader.RawItem helmet = new BukkitInventoryReader.RawItem(
                103, Material.IRON_HELMET, 1, 0, false, null, false);
        BukkitInventoryReader.RawInventoryData raw = new BukkitInventoryReader.RawInventoryData(
                Collections.singletonList(sword),
                Collections.singletonList(helmet),
                null,
                18.5,
                20,
                12);

        InventorySnapshot snapshot = BukkitInventoryReader.serialize(
                shitbotteam.ultra.minecraft.api.Player.offline("Steve"), raw);
        String json = snapshot.data().source();
        assertTrue(json.contains("\"id\":\"minecraft:diamond_sword\""));
        assertTrue(json.contains("\"damage\":5"));
        assertTrue(json.contains("\"unbreakable\":true"));
        assertTrue(json.contains("\"display_name\":\"Excalibur\""));
        assertTrue(json.contains("\"enchanted\":true"));
        assertTrue(json.contains("\"slot\":103"));
        assertTrue(json.contains("\"health\":18.5"));
    }

    @Test
    void foliaSchedulerMethodLookupMatchesAllSupportedOverloads() {
        assertFalse(BukkitSchedulerAdapter.detectFolia(BukkitCompatTest.class.getClassLoader()));
        Method global = BukkitSchedulerAdapter.executeMethod(GlobalSchedulerSim.class, 2);
        Method legacyRegion = BukkitSchedulerAdapter.executeMethod(LegacyRegionSchedulerSim.class, 3);
        Method entity = BukkitSchedulerAdapter.executeMethod(EntitySchedulerSim.class, 4);
        assertNotNull(global);
        assertNotNull(legacyRegion);
        assertNotNull(entity);
    }
}
