package com.gtnhrts.production.recipe;

import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationType;
import com.gtnhrts.world.WorldStation;
import java.util.List;
import java.util.Map;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GtOutputStacksTest {
    @Test void mixerPinPlansOnlyOutputSlotsPresentOnTheAssignedMachine() {
        var dust = new Item();
        var outputs = new ItemStack[]{new ItemStack(dust, 64, 102), new ItemStack(dust, 27, 102)};
        var sand = ItemKey.of("minecraft:sand");
        var key = ItemKey.of("test:dust");
        var recipe = new RecipeStep("gt:gt.recipe.mixer:4:test:dust@0", RecipeStep.Kind.GT_MACHINE,
                "gt.recipe.mixer", 2, -1, 400, List.of(IngredientSpec.consumed(sand, 55)), List.of(),
                false, key, 91, List.of()).withSplitYield(GtOutputStacks.splitYield(outputs, null, 0, 91));
        var mv = new WorldStation(new BlockPos3(4, 70, 4), StationType.GT_SINGLEBLOCK,
                recipe.machineId, "MV", 2, -1, -1).withExtraTag("gt:out_slots=1");
        var hv = new WorldStation(new BlockPos3(5, 70, 4), StationType.GT_SINGLEBLOCK,
                recipe.machineId, "HV", 3, -1, -1).withExtraTag("gt:out_slots=4");
        var slots = StageMetrics.machineSlots(recipe);
        var limited = slots.matchStation(mv, recipe);
        assertEquals(64, limited.primaryOutputCount);
        assertEquals(91, slots.matchStation(hv, recipe).primaryOutputCount);
        assertFalse(slots.fits(mv, recipe));
        assertFalse(slots.fits(hv, limited));
        assertTrue(slots.fits(mv, limited));
        var pin = PinnedRecipeSpec.encode(recipe);
        assertTrue(PinnedRecipeSpec.matchesExactRecipe(limited, pin));
        for (var machine : List.of(mv, hv)) {
            var plan = ProductionPlanner.plan(key, 91, true, Map.of(sand, 110), List.of(machine),
                    item -> item.equals(key) ? List.of(recipe) : List.of(), Map.of(key.canonicalKey(), pin), null);
            assertEquals(1, plan.stages.size());
            assertEquals(machine == mv ? 2 : 1, plan.stages.get(0).batches);
        }
    }

    @Test void countsSplitStacksOnceAndKeepsOtherProductsAndChancesSeparate() {
        var dust = new Item();
        var outputs = new ItemStack[]{new ItemStack(dust, 64, 102), new ItemStack(dust, 27, 102),
                new ItemStack(dust, 10, 103), new ItemStack(dust, 2, 102), new ItemStack(dust, 1, 102)};
        outputs[4].setStackDisplayName("separate");
        int[] chances = {10000, 10000, 10000, 5000};
        assertEquals(91, GtOutputStacks.yieldAt(outputs, chances, 0));
        assertEquals(0, GtOutputStacks.yieldAt(outputs, chances, 1));
        assertEquals(10, GtOutputStacks.yieldAt(outputs, chances, 2));
        assertEquals(2, GtOutputStacks.yieldAt(outputs, chances, 3));
        assertEquals(1, GtOutputStacks.yieldAt(outputs, chances, 4));
    }
}
