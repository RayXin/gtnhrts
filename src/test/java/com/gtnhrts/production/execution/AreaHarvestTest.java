package com.gtnhrts.production.execution;

import com.gtnhrts.world.BlockPos3;
import org.junit.jupiter.api.Test;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class AreaHarvestTest {
    @Test void facesAndExpandedHeadsUseTheActualHitPlane() {
        var center = new BlockPos3(-4, 37, 17);
        for (int side = 0; side < 6; side++) {
            var cells = AreaHarvest.plane(center, side, 0, 1, 1);
            assertEquals(9, new HashSet<>(cells).size());
            assertTrue(cells.contains(center));
            for (var p : cells) {
                assertTrue(p.distSq(center) <= 2);
                assertTrue(side < 2 ? p.y == 37 : side < 4 ? p.z == 17 : p.x == -4);
            }
        }
        var north = AreaHarvest.plane(center, 1, 0, 2, 1);
        var west = AreaHarvest.plane(center, 0, -90, 2, 1);
        assertEquals(15, north.size());
        assertTrue(north.contains(center.offset(2, 0, -1)));
        assertFalse(west.contains(center.offset(2, 0, -1)));
        assertTrue(west.contains(center.offset(1, 0, 2)));
    }
}
