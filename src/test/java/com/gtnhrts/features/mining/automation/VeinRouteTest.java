package com.gtnhrts.features.mining.automation;

import com.gtnhrts.world.BlockPos3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VeinRouteTest {
    private final BlockPos3 feet = new BlockPos3(150, 40, 22);

    @Test void reopenOnlyTheNearFaceOfAnExposedOre() {
        var ore = feet.offset(0, 2, -2);
        assertTrue(VeinRoute.sideWall(feet, ore, feet.offset(0, 2, -1)));
        assertFalse(VeinRoute.sideWall(feet, ore, feet.offset(0, 2, -3)));
        assertFalse(VeinRoute.sideWall(feet, ore, feet.offset(0, 2, 0)));
        assertFalse(VeinRoute.sideWall(feet, ore, ore.down()));
        assertFalse(VeinRoute.sideWall(feet, ore.down(3), feet.offset(0, -1, -1)));
        assertFalse(VeinRoute.sideWall(feet, ore.offset(0, 0, -4), feet.offset(0, 2, -5)));
    }

    @Test void chooseVisibleUpperOreBeforeOpeningAPit() {
        var low = feet.offset(1, -1, 0);
        var upper = feet.offset(2, 1, 1);
        var blocked = feet.offset(1, 0, -1);
        var result = VeinRoute.next(feet, List.of(low, upper, blocked), p -> !blocked.equals(p), p -> true);
        assertEquals(new VeinRoute.Step(upper, false), result);
    }

    @Test void clearOnlyTheReachableLowCeilingInFrontOfAnExposedOre() {
        var roof = feet.offset(1, 1, 0);
        var ore = feet.offset(2, 0, 0);
        assertEquals(new VeinRoute.Step(roof, true),
                VeinRoute.next(feet, List.of(ore), roof::equals, roof::equals));
        assertEquals(new VeinRoute.Step(ore, false),
                VeinRoute.next(feet, List.of(ore), roof::equals, p -> false));
        assertFalse(VeinRoute.next(feet, List.of(feet.offset(4, 0, 0)), roof::equals, roof::equals).headroom());
        assertNull(VeinRoute.next(feet, List.of(), p -> true, p -> true));
    }

    @Test void preservesAClimbableStairInANetherDeposit() {
        var ore = feet.offset(2, -1, 0);
        var roof = ore.up(2);
        assertEquals(new VeinRoute.Step(roof, true),
                VeinRoute.next(feet, List.of(ore), p -> true, roof::equals));
        assertEquals(roof, VeinRoute.clearance(feet, ore, roof::equals));
        assertNull(VeinRoute.clearance(feet, ore, feet.up(2)::equals));
    }

    @Test void opensJustOneReachableCornerBetweenAdjacentOres() {
        var ore = feet.offset(2, 0, 1);
        var wall = feet.offset(2, 0, 0);
        var next = VeinRoute.corner(feet, List.of(ore), wall::equals);
        assertEquals(new VeinRoute.Step(wall, true), next);
        assertNull(VeinRoute.corner(feet, List.of(ore), p -> false));
        assertNull(VeinRoute.corner(feet, List.of(ore.down()), wall.down()::equals));
        assertNull(VeinRoute.corner(feet, List.of(ore), feet::equals));
        assertNull(VeinRoute.corner(feet, List.of(ore.offset(6, 0, 0)), p -> true));
    }

    @Test void clearsAStoneAboveTheNextStepForAnElevatedDrop() {
        var ore = feet.offset(0, 1, -2);
        var roof = feet.offset(0, 2, -1);
        assertEquals(roof, VeinRoute.clearance(feet, ore, roof::equals));
        assertEquals(feet.up(2), VeinRoute.clearance(feet, ore, p -> true));
        assertNull(VeinRoute.clearance(feet, ore, feet.offset(0, 2, 1)::equals));
    }

    @Test void cutsOnlyTheReachableRockInAMissingPickupStance() {
        var drop = feet.offset(2, 0, -2);
        var near = feet.offset(1, 0, -1);
        var floor = near.down();
        var next = VeinRoute.pickupAccess(feet, drop, floor::equals, near.up()::equals, near::equals, near::equals);
        assertEquals(near, next);
        assertNull(VeinRoute.pickupAccess(feet, drop, p -> false, near.up()::equals, near::equals, near::equals));
        assertNull(VeinRoute.pickupAccess(feet, drop, floor::equals, near.up()::equals, near::equals, p -> false));
        assertNull(VeinRoute.pickupAccess(feet, drop, floor::equals, near.up()::equals, p -> false, near::equals));
        assertNull(VeinRoute.pickupAccess(feet, drop.down(3), floor::equals, near.up()::equals, near::equals, near::equals));
        assertEquals(near.up(), VeinRoute.pickupAccess(feet, drop, floor::equals, p -> false,
                p -> near.equals(p) || near.up().equals(p), p -> true));
    }
}
