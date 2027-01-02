package com.gtnhrts.features.mining.automation;

import com.gtnhrts.world.BlockPos3;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TunnelSafetyTest implements TunnelSafety.Terrain {
    private final BlockPos3 here = new BlockPos3(2, 44, -1);
    private final HashSet<BlockPos3> open = new HashSet<>();
    private final HashSet<BlockPos3> path = new HashSet<>();
    private final HashSet<BlockPos3> torches = new HashSet<>();
    @Override public boolean torch(BlockPos3 pos) { return torches.contains(pos); }
    @Override public boolean passage(BlockPos3 pos) { return path.contains(pos); }
    @Override public boolean air(BlockPos3 pos) { return open.contains(pos); }
    @Override public boolean solid(BlockPos3 pos) { return !air(pos); }
    private void carve(int x, int z) {
        open.add(here.offset(x, 0, z));
        open.add(here.offset(x, 1, z));
    }

    @Test void rejoiningTheLitHammerRowKeepsItsCornersOpenButStopsAtPitsAndOutsideCaves() {
        var row = new MiningArea(-899,-815,-1619,-1616,92,94);
        for (int x = -899; x <= -866; x++) for (int y = 92; y <= 94; y++)
            for (int z = -1619; z <= -1617; z++) open.add(new BlockPos3(x,y,z));
        assertTrue(TunnelSafety.litPassage(this,row).isEmpty());
        var lamp = new BlockPos3(-874,92,-1618);
        torches.add(lamp);
        open.remove(lamp);
        var corner = new BlockPos3(-868,93,-1617);
        var cave = corner.offset(0,0,1);
        open.add(cave);
        open.add(cave.up());
        open.add(new BlockPos3(-878,91,-1618));
        path.addAll(TunnelSafety.litPassage(this,row));
        assertTrue(path.contains(corner));
        assertFalse(path.contains(cave));
        assertFalse(path.contains(new BlockPos3(-879,93,-1618)));
        assertEquals(List.of(cave),TunnelSafety.openings(this,List.of(corner)));
    }

    @Test void sealsAcrossTheOutsideOfASectionWithoutFillingTheRoad() {
        var row = new MiningArea(here.x-3,here.x+3,here.z-1,here.z+2,here.y,here.y+2);
        for (int z=0;z<=3;z++) carve(0,z);
        var inside = here.offset(0,0,1);
        var mouth = inside.offset(0,0,1);
        var exposed = TunnelSafety.includeOpenCells(this,row,List.of(here));
        assertEquals(java.util.Set.of(here,here.up(),inside,inside.up()),java.util.Set.copyOf(exposed));
        path.addAll(exposed);
        assertEquals(java.util.Set.of(mouth,mouth.up()),java.util.Set.copyOf(TunnelSafety.openings(this,exposed)));
    }

    @Test void inspectsCeilingPitAndMineshaftAcrossTheWholeHammerFace() {
        var face = List.of(here,here.up(),here.up(2));
        open.addAll(face);
        var pit = here.down();
        var roof = here.up(3);
        var side = here.offset(1,1,0);
        var retreat = here.offset(-1,0,0);
        open.addAll(List.of(pit,pit.down(),roof,roof.up(),side,retreat,retreat.up()));
        path.addAll(List.of(retreat,retreat.up()));
        var shaft = side.offset(1,0,0);
        var terrain = new TunnelSafety.Terrain() {
            public boolean air(BlockPos3 p) { return open.contains(p); }
            public boolean solid(BlockPos3 p) { return !air(p); }
            public boolean structure(BlockPos3 p) { return shaft.equals(p); }
            public boolean passage(BlockPos3 p) { return path.contains(p); }
        };
        assertEquals(java.util.Set.of(pit,roof,side),java.util.Set.copyOf(TunnelSafety.openings(terrain,face)));
    }

    @Test void allMiningFacesNeedTorchesEvenInDirectSunlight() {
        assertTrue(TunnelSafety.needsTorch(here, here.offset(3, 0, -4), 15));
        assertTrue(TunnelSafety.needsTorch(here, null, 0));
        assertTrue(TunnelSafety.needsTorch(here, here.up(20), 10));
        assertFalse(TunnelSafety.needsTorch(here, here.up(20), 15));
        assertFalse(TunnelSafety.needsTorch(here, null, 11));
    }

    @Test void closesBothHeightsOnlyOnTheCaveSide() {
        for (int i = -3; i < 4; i++) { carve(i, 0); carve(i, 2); }
        carve(0, 1);
        assertEquals(List.of(here.offset(0, 0, 1), here.offset(0, 1, 1)),
                TunnelSafety.breach(this, here, here.offset(1, 0, 0)));
        carve(-1, 1);
        assertEquals(4, TunnelSafety.breach(this, here, null).size());
        assertTrue(TunnelSafety.breach(this, here, here.offset(0, 0, 1)).isEmpty());
    }

    @Test void leavesNarrowCrossingsAndTheSurfaceOpen() {
        for (int i = -3; i < 4; i++) { carve(0, i); if (i > 0) carve(i, 0); }
        assertTrue(TunnelSafety.breach(this, here, null).isEmpty());
        open.add(here.offset(2, 2, 0));
        assertEquals(2, TunnelSafety.breach(this, here, null).size());
        for (int i = 2; i <= 4; i++) open.add(here.up(i));
        assertTrue(TunnelSafety.breach(this, here, null).isEmpty());
    }

    @Test void neverSealsTheRetreatThroughAWideOrTallMine() {
        for (int i = -3; i < 4; i++) { carve(i, 0); carve(i, -2); }
        carve(0, -1);
        carve(1, -1);
        open.add(here.offset(1, 2, -2));
        assertEquals(4, TunnelSafety.breach(this, here, null).size());
        path.add(here.offset(1, 0, -1));
        assertTrue(TunnelSafety.breach(this, here, null).isEmpty());
    }

    @Test void closesTheThroatBeforeEnteringAnOpenCavern() {
        for (int x = -3; x <= 0; x++) carve(x, 0);
        for (int z = -4; z <= 4; z++) for (int x = 1; x <= 3; x++) {
            carve(x, z);
            open.add(here.offset(x, 2, z));
        }
        var mouth = here.offset(1, 0, 0);
        assertEquals(List.of(mouth, mouth.up()), TunnelSafety.breach(this, here, mouth));
        open.add(here.up(2));
        assertEquals(List.of(mouth, mouth.up(), mouth.up(2)), TunnelSafety.breach(this, here, mouth));
        path.add(here.offset(2, 0, 0));
        assertTrue(TunnelSafety.breach(this, here, null).isEmpty());
    }

    @Test void stopsAtALowCaveWithoutClosingANarrowCrossing() {
        for (int x = -3; x < 5; x++) carve(x, 0);
        for (int z = -2; z <= 2; z++) carve(2, z);
        var mouth = here.offset(1, 0, 0);
        assertTrue(TunnelSafety.breach(this, here, mouth).isEmpty());
        for (int z = -2; z <= 2; z++) carve(3, z);
        assertEquals(List.of(mouth, mouth.up()), TunnelSafety.breach(this, here, mouth));
    }

    @Test void sealsAChamberAtACrossingEvenWhenThePlannedStepIsInside() {
        for (int i = -3; i <= 3; i++) { carve(i, 0); carve(0, i); }
        assertTrue(TunnelSafety.breach(this, here, null).isEmpty());
        for (int i = -2; i <= 2; i++) carve(i, 2);
        open.add(here.offset(0, 2, 2));
        var mouth = here.offset(0, 0, 1);
        assertEquals(List.of(mouth, mouth.up()), TunnelSafety.breach(this, here, mouth));
        path.add(mouth);
        assertTrue(TunnelSafety.breach(this, here, null).isEmpty());
    }

    @Test void doesNotWallThePlayerInTheMiddleOfAnOpenRoom() {
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) carve(x, z);
        assertTrue(TunnelSafety.breach(this, here, here.offset(0, 0, 1)).isEmpty());
    }

    @Test void sealsFiveWideSideOpeningAndLeavesTheStraightShaftOpen() {
        for (int x = -4; x <= 4; x++) { carve(x, 0); carve(x, 2); }
        for (int x = -2; x <= 2; x++) carve(x, 1);
        var wall = TunnelSafety.breach(this, here, here.offset(3, 0, 0));
        assertEquals(10, wall.size());
        assertTrue(wall.stream().allMatch(p -> p.z == here.z + 1));
        open.clear();
        for (int x = -4; x <= 4; x++) carve(x, 0);
        assertTrue(TunnelSafety.breach(this, here, here.offset(1, 0, 0)).isEmpty());
    }

    @Test void stopsAnUnlitDropAndPreservesAVisitedReturnPath() {
        for (int x = -2; x <= 2; x++) carve(x, 0);
        open.add(here.offset(1, -1, 0));
        assertTrue(TunnelSafety.breach(this, here, here.offset(1, 0, 0)).isEmpty());
        open.add(here.offset(1, -2, 0));
        assertEquals(2, TunnelSafety.breach(this, here, here.offset(1, 0, 0)).size());
        path.add(here.offset(1, 0, 0));
        assertTrue(TunnelSafety.breach(this, here, null).isEmpty());
    }
}
