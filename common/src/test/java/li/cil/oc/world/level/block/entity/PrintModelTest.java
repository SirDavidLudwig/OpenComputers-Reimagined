package li.cil.oc.world.level.block.entity;

import li.cil.oc.core.component.Arguments;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PrintModelTest {
    @Test void savedShapeKeepsTheFullTextureAndTint() {
        var model = new PrintModel();
        assertTrue(model.add(new Arguments(0,0,0,16,16,16,"a".repeat(64),0x123456)));
        assertEquals(new PrintModel.Cost(2048,256),model.cost());
        var copy = PrintModel.load(model.save());
        assertEquals(model.off,copy.off);
        assertEquals(0xff123456,copy.off.getFirst().tint());
    }

    @Test void rejectEmptyAndExcessBoxesWithoutChangingExistingGeometry() {
        var model = new PrintModel();
        assertThrows(IllegalArgumentException.class,() -> model.add(new Arguments(1,0,0,1,16,16,"stone")));
        var shape = new Arguments(0,0,0,1,1,1,"stone");
        for (int i=0; i<24; i++) assertTrue(model.add(shape));
        assertFalse(model.add(shape));
        assertTrue(model.add(new Arguments(0,0,0,2,1,2,"stone",true)));
        assertEquals(24,model.off.size());
        assertEquals(1,model.on.size());
    }
}
