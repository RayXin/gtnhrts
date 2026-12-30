package com.gtnhrts.world;

import cpw.mods.fml.common.Loader;
import gregtech.api.metatileentity.implementations.MTECable;
import gregtech.api.metatileentity.implementations.MTEFluidPipe;
import gregtech.api.metatileentity.implementations.MTEItemPipe;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

class PipeSafetyTest {
    @Test void fluidPipeIsUnsafeBeforeAnySteamIsVisible() {
        try (var loader = mockStatic(Loader.class)) {
            assertTrue(GtMachineInspector.mayCarryFluid(MTEFluidPipe.class));
            assertTrue(GtMachineInspector.mayCarryFluid(null));
            assertFalse(GtMachineInspector.mayCarryFluid(MTEItemPipe.class));
            assertFalse(GtMachineInspector.mayCarryFluid(MTECable.class));
        }
    }
}
