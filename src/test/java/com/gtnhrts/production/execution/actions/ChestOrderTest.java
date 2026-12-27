package com.gtnhrts.production.execution.actions;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.gtnhrts.production.execution.actions.ChestOrder.*;

class ChestOrderTest {
    @Test void fillsPartialStackBeforeMovingAnythingElse() {
        assertEquals(new Move(3, 1, 12, false), ChestOrder.next(Arrays.asList(null, new Stack("coal", 52, 64),
                new Stack("iron", 32, 64), new Stack("coal", 24, 64))));
        assertEquals(new Move(1, 0, 1, false), ChestOrder.next(List.of(
                new Stack("egg", 15, 16), new Stack("egg", 16, 16))));
    }

    @Test void sortsFullChestAndNeverCombinesDifferentTags() {
        assertEquals(new Move(2, 0, 8, true), ChestOrder.next(List.of(
                new Stack("ore:iron", 7, 64), new Stack("ore:tin", 4, 64), new Stack("ore:copper", 8, 64))));
        assertNull(ChestOrder.next(Arrays.asList(new Stack("coal", 64, 64), new Stack("coal", 4, 64),
                new Stack("pack:a", 1, 1), new Stack("pack:b", 1, 1), null)));
    }

    @Test void movesIntoAnEmptySlotAndLeavesNoHoles() {
        assertEquals(new Move(2, 0, 1, false), ChestOrder.next(Arrays.asList(null,
                new Stack("tools", 1, 1), new Stack("coal", 1, 64), null)));
        assertNull(ChestOrder.next(Arrays.asList(null, null, null)));
    }
}
