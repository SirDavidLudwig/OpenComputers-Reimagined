package li.cil.oc.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ComputerConfigTest {
    @Test
    void hostsCanChooseIndependentThreadCounts() {
        var first = new ComputerConfig(1);
        var second = new ComputerConfig(64);

        assertEquals(1, first.workerThreads());
        assertEquals(64, second.workerThreads());
        assertEquals(4, ComputerConfig.DEFAULT.workerThreads());
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 65})
    void rejectsInvalidThreadCounts(int count) {
        assertThrows(IllegalArgumentException.class, () -> new ComputerConfig(count));
    }
}
