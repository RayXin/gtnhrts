package com.gtnhrts.features.survival;

import com.gtnhrts.world.BlockPos3;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SlimeTreeHarvestTest {
    private final BlockPos3 feet = new BlockPos3(30, 160, -20);
    private final Set<BlockPos3> wood = new HashSet<>(), soil = new HashSet<>(), leaves = new HashSet<>();

    private BlockPos3 plant(int x, int y, int z, int height) {
        var p = feet.offset(x, y, z);
        soil.add(p.down());
        for (int i = 0; i < height; i++) wood.add(p.up(i));
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) leaves.add(p.offset(dx, height, dz));
        return p;
    }

    @Test void collectsVisibleMatureTreesInFrontNearestFirstAcrossChangesInElevation() {
        var near = plant(-1, 1, 3, 5);
        var far = plant(4, -2, 12, 8);
        var behind = plant(0, 0, -8, 7);
        plant(0, 0, 17, 6);
        plant(9, 0, 2, 6);
        plant(-2, 0, 7, 3);
        plant(0, 0, 10, 5);
        var result = SlimeTreeHarvest.survey(feet, 0, wood::contains, soil::contains, leaves::contains, p -> p.z != feet.z + 10);
        assertEquals(List.of(new SlimeTreeHarvest.Tree(near, 5), new SlimeTreeHarvest.Tree(far, 8)), result);
        assertEquals(List.of(new SlimeTreeHarvest.Tree(behind, 7)),
                SlimeTreeHarvest.survey(feet, 180, wood::contains, soil::contains, leaves::contains, p -> true));
    }

    @Test void gelBuildingsAndProtectedTrunksAreNotTrees() {
        var p = plant(-4, 0, 0, 5);
        assertTrue(SlimeTreeHarvest.survey(feet, 90, wood::contains, soil::contains, n -> false, n -> true).isEmpty());
        assertTrue(SlimeTreeHarvest.survey(feet, 90, wood::contains, n -> false, leaves::contains, n -> true).isEmpty());
        wood.remove(p.up(3));
        assertTrue(SlimeTreeHarvest.survey(feet, 90, wood::contains, soil::contains, leaves::contains, n -> true).isEmpty());
    }
}
