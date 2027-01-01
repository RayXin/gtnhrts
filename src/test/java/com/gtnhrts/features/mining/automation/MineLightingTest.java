package com.gtnhrts.features.mining.automation;

import com.gtnhrts.world.BlockPos3;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MineLightingTest implements MineLighting.Floor {
    private final BlockPos3 feet = new BlockPos3(2, 39, -9);
    private final Set<BlockPos3> air = new HashSet<>(), floor = new HashSet<>(), unsafe = new HashSet<>();
    private final Map<BlockPos3, Integer> levels = new HashMap<>();

    private BlockPos3 open(int x, int y, int z, int light) {
        var p = feet.offset(x, y, z);
        floor.add(p.down());
        air.add(p);
        air.add(p.up());
        levels.put(p, light);
        return p;
    }

    public boolean clear(BlockPos3 pos) { return air.contains(pos); }
    public boolean support(BlockPos3 pos) { return floor.contains(pos); }
    public int light(BlockPos3 pos) { return levels.getOrDefault(pos, 0); }
    public boolean spawnable(BlockPos3 pos) { return !unsafe.contains(pos); }

    @Test void ignoresDarkSpaceOutsideThisExcavationAndLightsOnlyItsOwnFloor() {
        for (int x = -4; x <= 4; x++) open(x,0,0,x >= 0 ? 8 : 2);
        assertNull(MineLighting.choose(this,feet,p -> true,p -> p.x >= feet.x));
        var far = feet.offset(3,0,0);
        levels.put(far,7);
        assertEquals(far,MineLighting.choose(this,feet,p -> true,p -> p.x >= feet.x));
    }

    @Test void usesBlockLightAtTheDarkFloorEvenWhenPlayerIsBright() {
        for (int x = 0; x <= 4; x++) open(x, 0, 0, 11 - x);
        assertEquals(feet.offset(4, 0, 0), MineLighting.choose(this, feet, p -> true));
        levels.put(feet.offset(4, 0, 0), 8);
        assertNull(MineLighting.choose(this, feet, p -> fail("Bright tunnels need no placement ray")));
    }

    @Test void skipsClosedRoomsLowCeilingsAndUnspawnableFloors() {
        open(0, 0, 0, 8);
        open(2, 0, 0, 0);
        air.remove(open(0, 0, 1, 0).up());
        unsafe.add(open(-1, 0, 0, 4));
        assertNull(MineLighting.choose(this, feet, p -> true));
    }

    @Test void coversBothEndsWithOneReachableTorchAndDoesNotRepeatIt() {
        for (int x = -5; x <= 5; x++) open(x, 0, 0, 1);
        var torch = MineLighting.choose(this, feet, p -> !p.equals(feet));
        assertEquals(1, feet.manhattan(torch));
        levels.replaceAll((p, old) -> 14 - p.manhattan(torch));
        assertNull(MineLighting.choose(this, feet, p -> true));
    }

    @Test void followsStairsOnlyWithHeadClearance() {
        open(0, 0, 0, 10);
        var step = open(1, 1, 0, 2);
        assertNull(MineLighting.choose(this, feet, p -> true));
        air.add(feet.up(2));
        assertEquals(step, MineLighting.choose(this, feet, p -> true));
        assertNull(MineLighting.choose(this, feet, p -> false));
    }

    @Test void lightCannotJumpAcrossTheWallBetweenTwoBranches() {
        open(0, 0, 0, 11);
        for (int z = 0; z <= 4; z++) {
            open(1, 0, z, z == 4 ? 5 : 8);
            open(-1, 0, z, 8);
        }
        assertNull(MineLighting.choose(this, feet, p -> p.equals(feet.offset(-1, 0, 4))));
        assertEquals(feet.offset(1, 0, 4), MineLighting.choose(this, feet, p -> true));
    }

    @Test void doesNotPlantAnotherTorchNextToAWorkingOneOnApproach() {
        for (int x = -1; x <= 6; x++) open(x, 0, 0, 13 - x);
        assertNull(MineLighting.choose(this, feet, p -> feet.distSq(p) <= 16));
        var next = feet.offset(3, 0, 0);
        assertEquals(feet.offset(6, 0, 0), MineLighting.choose(this, next, p -> next.distSq(p) <= 16));
    }
}
