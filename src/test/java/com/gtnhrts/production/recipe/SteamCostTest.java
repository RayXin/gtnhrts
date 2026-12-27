package com.gtnhrts.production.recipe;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SteamCostTest {
    @Test void preservesGtPowerWhenPinningInputsAndChoosingTools() {
        var alloy = new RecipeStep("alloy", RecipeStep.Kind.GT_MACHINE, "gt.recipe.alloysmelter", 1, -1, 50,
                List.of(), List.of(), false, ItemKey.of("gregtech:gt.metaitem.01", 11308), 1, List.of()).withBaseEUt(15);
        assertEquals(3000L, alloy.steamPerBatch());
        assertEquals(3000L, alloy.withPinnedInputs(List.of(), List.of()).withToolChoice(List.of(), List.of()).steamPerBatch());
    }

    @Test void steamFurnacesUseFixedConsumptionRegardlessOfVanillaSmeltingTime() {
        var furnace = new RecipeStep("ore", RecipeStep.Kind.SMELTING, "gt.recipe.furnace", 0, -1, 200,
                List.of(), List.of(), false, ItemKey.of("minecraft:iron_ingot"), 1, List.of());
        assertEquals(2048L, furnace.steamPerBatch());
    }
}
