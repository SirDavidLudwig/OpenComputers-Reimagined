package li.cil.oc.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import net.neoforged.fml.config.IConfigSpec;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OCConfigTest {
    @Test
    void missingSettingsGetTheOriginalThreadCount() {
        var config = CommentedConfig.inMemory();
        OCConfig.SPEC.correct(config);
        assertEquals(Boolean.FALSE, config.get("hardDrives.durabilityEnabled"));
        assertEquals(10000, config.getInt("hardDrives.durability"));
        assertEquals(0.001, config.<Double>get("hardDrives.readWearChance"));
        assertEquals(0.002, config.<Double>get("hardDrives.writeWearChance"));
        assertEquals("", config.<String>get("internet.allowedOrigins"));
        assertEquals(4, config.getInt("computer.threads"));
        assertEquals(Boolean.TRUE, config.get("computer.unlimitedPower"));
        assertEquals(0, config.getInt("computer.energyPerTick"));
        assertEquals(256, config.getInt("computer.maxSignalQueueSize"));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 7, 64})
    void readsConfiguredThreadCount(int threads) {
        var config = CommentedConfig.inMemory();
        config.set("computer.threads", threads);
        config.set("computer.maxSignalQueueSize", 512);
        OCConfig.SPEC.correct(config);
        OCConfig.SPEC.acceptConfig(new IConfigSpec.ILoadedConfig() {
            public CommentedConfig config() { return config; }
            public void save() {}
        });
        try {
            assertEquals(threads, OCConfig.COMPUTER_THREADS.getAsInt());
            assertEquals(threads, OCConfig.computerConfig().workerThreads());
            assertEquals(512, OCConfig.computerConfig().maxSignalQueueSize());
        } finally {
            OCConfig.SPEC.acceptConfig(null);
            OCConfig.SPEC.resetCaches(ModConfigSpec.RestartType.GAME);
        }
    }

    @Test
    void correctsInvalidSignalLimits() {
        for (Object invalid : new Object[]{-1, 0, 255, "many"}) {
            var config = CommentedConfig.inMemory();
            config.set("computer.maxSignalQueueSize", invalid);
            OCConfig.SPEC.correct(config);
            assertTrue(config.getInt("computer.maxSignalQueueSize") >= 256);
        }
    }

    @Test
    void correctsInvalidThreadCounts() {
        for (Object invalid : new Object[]{0, -1, 65, "many"}) {
            var config = CommentedConfig.inMemory();
            config.set("computer.threads", invalid);
            OCConfig.SPEC.correct(config);
            int threads = config.getInt("computer.threads");
            assertTrue(threads >= 1 && threads <= 64);
        }
    }
}
