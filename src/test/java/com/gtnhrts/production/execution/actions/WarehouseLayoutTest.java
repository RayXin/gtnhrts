package com.gtnhrts.production.execution.actions;

import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.world.BlockPos3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.gtnhrts.production.execution.actions.WarehouseLayout.*;
import static com.gtnhrts.production.execution.actions.WarehouseLayout.Group.*;
import static org.junit.jupiter.api.Assertions.*;

class WarehouseLayoutTest {
    private final BlockPos3 a = new BlockPos3(5, 70, 5), b = a.offset(0, 1, 0), c = a.offset(6, 0, 0);

    @Test void usesOreTagsRatherThanJustModAndRegistryName() {
        String gt = "gregtech:gt.metaitem.01";
        assertEquals(METAL, group(new ItemKey(gt, 1, "Steel", Set.of("ingotSteel"))));
        assertEquals(DUST, group(new ItemKey(gt, 2, "Steel", Set.of("dustSteel"))));
        assertEquals(ELECTRIC, group(new ItemKey(gt, 3, "Cable", Set.of("cableGt01Copper"))));
        assertEquals(ORE, group(new ItemKey("minecraft:iron_ore", 0)));
        assertEquals(STONE, group(new ItemKey("minecraft:cobblestone", 0)));
    }

    @Test void aLargeGroupGetsAdjacentChestsAndTheSmallGroupKeepsItsOwn() {
        var plan = arrange(List.of(new Box(a, 27, Map.of(ORE, 25)), new Box(c, 27, Map.of(ORE, 8, FOOD, 12)),
                new Box(b, 27, Map.of())));
        assertEquals(Map.of(a, ORE, b, ORE, c, FOOD), plan.assignments());
        assertEquals(0, plan.extraChests());
    }

    @Test void usesLargeChestAndEstimatesShortageForIndependentBins() {
        var plan = arrange(List.of(new Box(a, 27, Map.of(FOOD, 19, DUST, 7)),
                new Box(b, 54, Map.of(ORE, 34, STONE, 15))));
        assertEquals(Map.of(a, FOOD, b, ORE), plan.assignments());
        assertEquals(2, plan.extraChests());
        assertEquals(0, arrange(List.of(new Box(a, 27, Map.of()))).extraChests());
    }
}
