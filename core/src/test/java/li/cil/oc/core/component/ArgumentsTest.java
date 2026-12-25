package li.cil.oc.core.component;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class ArgumentsTest {
    @Test
    void distinguishesNilFromMissingAndPreservesPositions() {
        var args = new Arguments(null, false, Map.of(0, "south"));
        assertEquals(3, args.count());
        assertNull(args.checkAny(0));
        assertFalse(args.isDefined(0));
        assertTrue(args.isDefined(1));
        assertFalse(args.isDefined(3));
        assertFalse(args.checkBoolean(1));
        assertEquals("south", args.checkTable(2).get(0));
        assertThrows(IndexOutOfBoundsException.class, () -> args.checkAny(-1));
    }

    @Test
    void errorsUseOneBasedPositionsAndGuestTypes() {
        var args = new Arguments(true, null, "3");
        assertEquals("bad argument #1 (string expected, got boolean)",
                assertThrows(IllegalArgumentException.class, () -> args.checkString(0)).getMessage());
        assertEquals("bad argument #2 (boolean expected, got nil)",
                assertThrows(IllegalArgumentException.class, () -> args.checkBoolean(1)).getMessage());
        assertEquals("bad argument #3 (integer expected, got string)",
                assertThrows(IllegalArgumentException.class, () -> args.checkInteger(2)).getMessage());
        assertEquals("bad argument #4 (table expected, got no value)",
                assertThrows(IllegalArgumentException.class, () -> args.checkTable(3)).getMessage());
    }

    @Test
    void acceptsUtf8AndPreservesBinaryStrings() {
        byte[] binary = {0, -1, 42};
        var args = new Arguments("hé", "世界".getBytes(UTF_8), binary);
        assertArrayEquals("hé".getBytes(UTF_8), args.checkByteArray(0));
        assertEquals("hé", args.checkString(0));
        assertEquals("世界", args.checkString(1));
        assertArrayEquals(binary, args.checkByteArray(2));
        assertThrows(IllegalArgumentException.class, () -> args.checkByteArray(3));
    }

    @Test
    void convertsLuaNumbersLikeOpenComputers() {
        var args = new Arguments(-3.75, Double.POSITIVE_INFINITY, Long.MIN_VALUE, Double.NaN, 7L);
        assertEquals(-3.75, args.checkDouble(0));
        assertEquals(-3, args.checkInteger(0));
        assertEquals(Integer.MAX_VALUE, args.checkInteger(1));
        assertEquals(Integer.MIN_VALUE, args.checkInteger(2));
        assertThrows(IllegalArgumentException.class, () -> args.checkInteger(3));
        assertEquals(7, args.checkInteger(4));
    }
}
