package com.gtnhrts.features.survival;

import com.gtnhrts.world.BlockPos3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WorkAreaTest {
    private final BlockPos3 start = new BlockPos3(-2, 70, -3);

    @Test void measuresGroveClearanceBeyondEveryEdgeIncludingCorners() {
        var grove = new WorkArea(start, 8, 1, 5);
        assertEquals(0, grove.columnDistance(start.offset(7, 1, 4)));
        assertEquals(1, grove.columnDistance(start.offset(-1, 0, 0)));
        assertEquals(2, grove.columnDistance(start.offset(9, 0, 6)));
        assertEquals(3, grove.columnDistance(start.offset(10, 0, 1)));
        assertEquals(3, grove.columnDistance(start.offset(0, 0, -3)));
    }

    @Test void visitsEachColumnOnceAndTurnsAtTheEdge() {
        var area = new WorkArea(start, 2, 2, 2);
        assertEquals(List.of(start, start.offset(1, 0, 0), start.offset(1, 0, 1), start.offset(0, 0, 1)), area.layer(0));
        assertTrue(area.includesColumn(start.up(10)));
        assertFalse(area.includesColumn(start.offset(-1, 0, 0)));
        assertFalse(area.includesColumn(start.offset(0, 0, 2)));
    }

    @Test void rejectsInvalidOrOversizeRegionsBeforeWork() {
        assertThrows(IllegalArgumentException.class, () -> new WorkArea(start, 64, 2, 64));
        assertThrows(IllegalArgumentException.class, () -> new WorkArea(start, -1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new WorkArea(start.up(180), 2, 6, 1));
        assertThrows(IllegalArgumentException.class, () -> new WorkArea(new BlockPos3(Integer.MIN_VALUE, 70, 0), 1, 1, 1));
    }
}
