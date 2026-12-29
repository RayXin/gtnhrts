package com.gtnhrts.building.projection;

import com.gtnhrts.world.BlockPos3;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class BaseLayoutTest {
    private final BlockPos3 feet = new BlockPos3(-13, 65, 4);

    @Test void alignsToPlayerAndKeepsTheAisleAndExpansionClear() {
        var front = new int[][] {{0,1}, {-1,0}, {0,-1}, {1,0}};
        for (int i = 0; i < 4; i++) {
            var plan = BaseLayout.find(feet, 90 * i, p -> true);
            var entrance = feet.offset(2 * front[i][0], 0, 2 * front[i][1]);
            assertEquals(entrance, plan.entrance());
            assertEquals(7, plan.placements().size());
            assertEquals(7, plan.placements().stream().map(BaseLayout.Placement::pos).distinct().count());
            assertEquals(4, plan.zones().size());
            var chests = plan.placements().stream().filter(it -> it.part() == BaseLayout.Part.CHEST).toList();
            assertEquals(4, chests.size());
            for (var c : chests) {
                assertEquals(1, chests.stream().filter(o -> c.pos().manhattan(o.pos()) == 1).count());
                assertEquals(2, (c.pos().x - entrance.x) * front[i][1] - (c.pos().z - entrance.z) * front[i][0]);
            }
            for (int z = 0; z < 9; z++) for (int x = -3; x <= 3; x++) {
                if (z < 6 && Math.abs(x) > 1) continue;
                var p = plan.at(x, z);
                assertFalse(plan.placements().stream().anyMatch(it -> it.pos().equals(p)));
            }
        }
    }

    @Test void movesTheEntireSiteWhenObstructedAndRejectsChangedGround() {
        var blocked = Set.of(feet.offset(0, 0, 2), feet.offset(-2, 0, 4));
        var plan = BaseLayout.find(feet, 0, p -> !blocked.contains(p));
        assertNotNull(plan);
        assertNotEquals(feet.offset(0, 0, 2), plan.entrance());
        assertTrue(plan.clear(p -> !blocked.contains(p)));
        assertFalse(plan.clear(p -> !p.equals(plan.at(0, 3))));
        assertNull(BaseLayout.find(feet, 0, p -> p.x == feet.x));
    }
}
