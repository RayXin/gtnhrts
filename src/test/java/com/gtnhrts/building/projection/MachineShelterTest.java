package com.gtnhrts.building.projection;

import com.gtnhrts.world.BlockPos3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MachineShelterTest {
    @Test void checkTopAndEachSideBeforePlacingAnElectricalMachine() {
        var pos = new BlockPos3(79, 170, 33);
        assertTrue(MachineShelter.exposed(pos, p -> p.equals(pos) ? 171 : 174));
        assertTrue(MachineShelter.exposed(pos, p -> p.equals(pos.offset(0, 0, -1)) ? 170 : 174));
        assertFalse(MachineShelter.exposed(pos, p -> p.equals(pos) ? 172 : 171));
    }
}
