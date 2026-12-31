package com.gtnhrts.features.mining.automation;

import com.gtnhrts.world.BlockPos3;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static com.gtnhrts.features.mining.automation.VeinOutline.Cell.*;
import static org.junit.jupiter.api.Assertions.*;

class VeinLayerCursorTest {
    private final BlockPos3 start = new BlockPos3(-4, 42, 0);

    @Test void unreachableOreStaysSkippedDuringGravelCheckAndNextBandStillOpens() {
        var bounds = new MiningArea(-4, -3, 0, 1, 37, 42);
        var route = new VeinLayerCursor(new VeinOutline(bounds, List.of()), start);
        BlockPos3 skipped = route.current();
        route.skip();
        BlockPos3 mined = route.current();
        route.advance(true);
        BlockPos3 last = route.current();
        route.advance(false);
        assertEquals(last, route.current());
        route.advance(false);
        assertEquals(mined, route.current());
        route.advance(false);
        assertNotEquals(skipped, route.current());
        assertEquals(37, route.face().bottom());
        assertNull(route.blocked());
    }

    @Test void probesAllFourSidesAndOnlyStopsAfterThreeEntireStoneFaces() {
        var nextOre = start.offset(0, -2, 4);
        var outline = VeinOutline.measure(Set.of(start), start, p -> {
            if (p.equals(nextOre)) return ORE;
            if (p.equals(start.offset(1, 0, 2)) || p.equals(start.offset(1, -1, 6))) return SOIL;
            return STONE;
        });
        assertEquals(5, outline.ore().south());
        assertEquals(9, outline.pilot().stream().mapToInt(p -> p.center().z).max().orElseThrow());
        assertEquals(-3, outline.pilot().stream().mapToInt(p -> p.center().z).min().orElseThrow());
        assertEquals(-7, outline.pilot().stream().mapToInt(p -> p.center().x).min().orElseThrow());
        assertEquals(-1, outline.pilot().stream().mapToInt(p -> p.center().x).max().orElseThrow());
        var route = new VeinLayerCursor(outline, start);
        assertEquals(start.offset(0, -1, 1), route.current());
        assertTrue(route.allowed(start.offset(1, -1, 8)));
        assertFalse(route.allowed(start.offset(3, -1, 8)));
        assertFalse(route.allowed(start.down(3)));
    }

    @Test void stopsAtAProtectedFaceAndDoesNotCrossAnEmptyChamber() {
        var outline = VeinOutline.measure(Set.of(start), start,
                p -> p.z > 0 ? OPEN : p.z < 0 ? BARRIER : STONE);
        assertTrue(outline.pilot().isEmpty());
    }

    @Test void includesHostRockAndVisitsEveryCellInEachBandBeforeGoingDeeper() {
        var bounds = new MiningArea(-5, 14, -3, 5, 37, 42);
        var route = new VeinLayerCursor(new VeinOutline(bounds, List.of()), start);
        Set<BlockPos3> visited = new HashSet<>();
        assertEquals(41, route.current().y);
        while (route.current() != null) {
            var p = route.current();
            assertTrue(bounds.contains(p.x, p.y, p.z));
            assertTrue(route.allowed(p));
            assertEquals(visited.size() < 19 * 8 * 3 ? 40 : 37, route.face().bottom());
            assertTrue(visited.add(p));
            route.advance(false);
        }
        assertEquals(19 * 8 * 6, visited.size());
    }

    @Test void aRefilledOrBlockedBlockPreventsTheNextBand() {
        var bounds = new MiningArea(-4, -3, 0, 1, 37, 42);
        var route = new VeinLayerCursor(new VeinOutline(bounds, List.of()), start);
        route.advance(true);
        route.advance(false);
        var last = route.current();
        route.advance(false);
        assertEquals(last, route.current());
        route.defer();
        route.advance(false);
        route.advance(false);
        assertNull(route.current());
        assertEquals(last, route.blocked());
        assertEquals(40, route.face().bottom());
    }

    @Test void retriesDeferredCellsFromTheOtherEndBeforeDescending() {
        var bounds = new MiningArea(-4, -3, 0, 1, 37, 42);
        var route = new VeinLayerCursor(new VeinOutline(bounds, List.of()), start);
        for (int i = 0; i < 3; i++) route.defer();
        for (var p : List.of(start.down(2), start, start.down())) {
            assertEquals(p, route.current());
            route.advance(false);
        }
        assertEquals(37, route.face().bottom());
        assertEquals(start.down(4), route.current());
    }

    @Test void measuredWidthIsNotFixedAndAnOreFreeBandEndsThePocket() {
        var survey = new OrePocketSurvey(-5, 15, -3, 3, 29, 42);
        Set<BlockPos3> ores = Set.of(start, start.offset(18,-3,1), start.down(10));
        while (!survey.scan(7, (x,y,z) -> ores.contains(new BlockPos3(x,y,z)))) {}
        var route = survey.planRoute(start, p -> ores.contains(p) ? ORE : STONE);
        assertEquals(19, route.bounds.east() - route.bounds.west());
        assertEquals(37, route.bounds.bottom());
        assertEquals(40, route.face().breakBounds(45).bottom());
        assertFalse(route.face().breakBounds(45).contains(start.x, 39, start.z));
        while (route.current() != null) {
            assertTrue(route.current().y >= 37);
            route.advance(false);
        }
    }
}
