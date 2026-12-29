package com.gtnhrts.ai;

import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.WorldStation;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StoragePageTest {
    private final BlockPos3 feet = new BlockPos3(5, 70, 2);
    private final ItemKey copper = new ItemKey("gt:ingot", 1);
    private final ItemKey tin = new ItemKey("gt:ingot", 2);

    @Test void pagesAcrossEmptyLocationsAndMultipleItemsWithoutLosingTheSource() {
        var box = feet.offset(2, 0, 0);
        var snapshot = Map.of(feet.up(), Map.<ItemKey, Integer>of(), box, Map.of(tin, 81, copper, 4),
                feet.up(4), Map.of(tin, 2), feet.up(5), Map.of(copper, 300));
        var first = StoragePage.read(snapshot, feet, 4, 0, 2);
        assertEquals(3, first.locations());
        assertEquals(2, first.nextOffset());
        assertTrue(first.boxes().get(0).items().isEmpty());
        assertEquals(box, first.boxes().get(1).pos());
        assertEquals(2, first.boxes().get(1).types());
        assertEquals(Map.entry(copper, 4), first.boxes().get(1).items().get(0));
        var last = StoragePage.read(snapshot, feet, 4, first.nextOffset(), 2);
        assertEquals(box, last.boxes().get(0).pos());
        assertEquals(Map.entry(tin, 81), last.boxes().get(0).items().get(0));
        assertEquals(Map.entry(tin, 2), last.boxes().get(1).items().get(0));
        assertEquals(-1, last.nextOffset());
        assertTrue(StoragePage.read(snapshot, feet, 4, Integer.MAX_VALUE, 2).boxes().isEmpty());
    }

    @Test void excludesVirtualInventoryEvenWhenWithinRadius() {
        var here = WorldStation.AE2_WIRELESS_POS;
        var page = StoragePage.read(Map.of(here, Map.of(tin, 82), here.down(100), Map.of(copper, 4)),
                here, 256, 0, 64);
        assertEquals(0, page.locations());
        assertTrue(page.boxes().isEmpty());
    }
}
