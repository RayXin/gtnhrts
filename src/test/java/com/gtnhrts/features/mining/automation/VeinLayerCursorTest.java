package com.gtnhrts.features.mining.automation;

import com.gtnhrts.world.BlockPos3;
import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VeinLayerCursorTest {
    private final BlockPos3 start = new BlockPos3(-4, 42, 0);

    @Test void completeMeasurementsSurviveReconnectOnlyForTheSameMineAndOre(@TempDir Path root) {
        var here = root.resolve("server_d-1");
        var box = new MiningArea(-32,10,-17,15,37,45);
        var ore = "gregtech:gt.blockores2@9840";
        assertNull(VeinMeasurement.read(here,start,ore));
        new VeinMeasurement(start,ore,box).save(here);
        assertEquals(box,VeinMeasurement.read(here,start,ore));
        assertNull(VeinMeasurement.read(root.resolve("server_d0"),start,ore));
        assertNull(VeinMeasurement.read(here,start,"gregtech:gt.blockores2@9035"));
        assertNull(VeinMeasurement.read(here,start.up(),ore));
        new VeinMeasurement(start,ore,new MiningArea(-1,10,-17,15,37,45)).save(here);
        assertNull(VeinMeasurement.read(here,start,ore));
    }

    @Test void unreachableOreStaysSkippedDuringGravelCheckAndNextBandStillOpens() {
        var bounds = new MiningArea(-4, -3, 0, 1, 37, 42);
        var route = new VeinLayerCursor(bounds);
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

    @Test void clearsEmptyStoneRowsToBothEdgesOnEveryLayer() {
        var seed = new BlockPos3(-15,42,1);
        var points = Set.of(seed,new BlockPos3(14,38,14));
        var survey = new VeinOutline(seed);
        while (!survey.scan(c -> true, points::contains)) {}
        var box = survey.area();
        assertEquals(new MiningArea(-15,15,1,15,37,42),box);
        var route = new VeinLayerCursor(box);
        for (int middle : List.of(41,38)) {
            assertEquals(new BlockPos3(-15,middle,2), route.current());
            for (int x = -15; x <= 14; x++) {
                assertEquals(new BlockPos3(x,middle,2), route.current());
                for (int i = 0; i < 9; i++) route.advance(false);
            }
            assertEquals(new BlockPos3(14,middle,5),route.current());
            for (int i = 0; i < 30 * 11 * 3; i++) route.advance(false);
        }
        assertNull(route.current());
    }

    @Test void unloadedEdgeCannotShrinkTheVein() {
        var scan = new VeinOutline(start);
        assertFalse(scan.scan(c -> false, start::equals));
        assertNotNull(scan.missing());
        assertThrows(IllegalStateException.class,scan::area);
        while (!scan.scan(c -> true,start::equals)) {}
        assertNull(scan.missing());
    }

    @Test void includesHostRockAndVisitsEveryCellInEachBandBeforeGoingDeeper() {
        var bounds = new MiningArea(-5, 14, -3, 5, 37, 42);
        var route = new VeinLayerCursor(bounds);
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

    @Test void repairsOnlyResidueOnceOnTheReturnTripBeforeTheNextRow() {
        var route = new VeinLayerCursor(new MiningArea(8,38,-81,-75,15,17));
        var row = route.row();
        var near = new BlockPos3(17,16,-81);
        var far = new BlockPos3(16,15,-79);
        var protectedCell = new BlockPos3(14,15,-81);
        while (row.equals(route.row())) {
            if (route.current().equals(protectedCell)) route.skip();
            else route.advance(true);
        }
        var next = route.current();
        route.finishRow(row,Set.of(near,far,protectedCell)::contains);
        assertEquals(near,route.current());
        assertEquals(0,route.approachSide());
        route.advance(true);
        assertEquals(far,route.current());
        route.advance(true);
        route.finishRow(row,p -> fail("Already repaired this row"));
        assertEquals(next,route.current());
        assertEquals(1,route.approachSide());
    }

    @Test void aRefilledOrBlockedBlockPreventsTheNextBand() {
        var bounds = new MiningArea(-4, -3, 0, 1, 37, 42);
        var route = new VeinLayerCursor(bounds);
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
        var route = new VeinLayerCursor(bounds);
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
        var route = survey.planRoute(new MiningArea(-5,15,-3,3,37,42));
        assertEquals(20, route.bounds.east() - route.bounds.west());
        assertEquals(37, route.bounds.bottom());
        assertEquals(40, route.face().breakBounds(45).bottom());
        assertFalse(route.face().breakBounds(45).contains(start.x, 39, start.z));
        while (route.current() != null) {
            assertTrue(route.current().y >= 37);
            route.advance(false);
        }
    }
}
