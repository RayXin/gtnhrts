package com.gtnhrts.ai;

import bq_standard.tasks.TaskLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TechnologyGoalTest {
    @Test void onlyUseMineHomesForVisibleWholeDimensionVisits() {
        var location = new TaskLocation();
        location.dim = -1;
        assertTrue(TechnologyGoal.dimensionOnly(location));
        location.range = 10;
        assertFalse(TechnologyGoal.dimensionOnly(location));
        location.range = -1;
        location.biome = 4;
        assertFalse(TechnologyGoal.dimensionOnly(location));
        location.biome = -1;
        location.structure = "Fortress";
        assertFalse(TechnologyGoal.dimensionOnly(location));
        location.structure = "";
        location.invert = true;
        assertFalse(TechnologyGoal.dimensionOnly(location));
        location.invert = false;
        location.hideInfo = true;
        assertFalse(TechnologyGoal.dimensionOnly(location));
    }
}
