package com.gtnhrts.production.recipe;

import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationType;
import com.gtnhrts.world.WorldStation;
import gregtech.api.util.GTRecipe;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GtOutputStacksTest {
    @Test void pinnedMixerOnlyUsesMachinesThatCanProduceTheWholeBatch() {
        var dust = new Item();
        var outputs = new ItemStack[]{new ItemStack(dust, 64, 102), null, new ItemStack(dust, 27, 102)};
        var input = new ItemStack(new Item(), 55, 3);
        var gt = mock(GTRecipe.class);
        gt.mInputs = new ItemStack[]{input};
        gt.mOutputs = outputs;
        gt.mDuration = 400;
        gt.mEUt = 60;
        when(gt.getInputChance(0)).thenReturn(10000);
        var recipes = new ArrayList<RecipeStep>();
        GtRecipeReader.collect(List.of(new InGameRecipeSource.IndexedGtRecipe("gt.recipe.mixer", gt, 0),
                new InGameRecipeSource.IndexedGtRecipe("gt.recipe.mixer", gt, 2)), recipes);
        assertEquals(1, recipes.size());
        var recipe = recipes.get(0);
        assertEquals(60, recipe.baseEUt());
        assertEquals(2, recipe.primarySlots());
        assertEquals(2, recipe.lastPrimarySlot());
        var sand = ItemKeyAdapter.fromStack(input);
        var key = ItemKeyAdapter.fromStack(outputs[0]);
        var mv = new WorldStation(new BlockPos3(4, 70, 4), StationType.GT_SINGLEBLOCK,
                recipe.machineId, "MV", 2, -1, -1).withExtraTag("gt:out_slots=1");
        var hv = new WorldStation(new BlockPos3(5, 70, 4), StationType.GT_SINGLEBLOCK,
                recipe.machineId, "HV", 3, -1, -1).withExtraTag("gt:out_slots=4");
        var twoSlots = new WorldStation(new BlockPos3(6, 70, 4), StationType.GT_SINGLEBLOCK,
                recipe.machineId, "MV", 2, -1, -1).withExtraTag("gt:out_slots=2");
        var slots = StageMetrics.machineSlots(recipe);
        assertNull(slots.matchStation(mv, recipe));
        assertFalse(slots.fits(mv, recipe));
        assertNull(slots.matchStation(twoSlots, recipe));
        assertEquals(91, slots.matchStation(hv, recipe).primaryOutputCount);
        var pin = PinnedRecipeSpec.encode(recipe);
        var plan = ProductionPlanner.plan(key, 91, true, Map.of(sand, 110), List.of(mv, twoSlots, hv),
                item -> item.equals(key) ? List.of(recipe) : List.of(), Map.of(key.canonicalKey(), pin), null);
        assertTrue(plan.success);
        assertEquals(1, plan.stages.size());
        var stage = plan.stages.get(0);
        assertEquals(hv, stage.station);
        assertEquals(1, stage.batches);
        assertEquals(91, stage.recipe.primaryOutputCount);
        assertEquals(60, stage.recipe.baseEUt());
        assertTrue(PinnedRecipeSpec.matchesExactRecipe(stage.recipe, pin));
    }

    @Test void countsSplitStacksOnceAndKeepsOtherProductsAndChancesSeparate() {
        var dust = new Item();
        var outputs = new ItemStack[]{new ItemStack(dust, 64, 102), new ItemStack(dust, 27, 102),
                new ItemStack(dust, 10, 103), new ItemStack(dust, 2, 102), new ItemStack(dust, 1, 102)};
        outputs[4].setStackDisplayName("separate");
        int[] chances = {10000, 10000, 10000, 5000};
        var batch = GtOutputBatch.of(outputs, chances, 0);
        assertEquals(91, batch.amount());
        assertEquals(0, GtOutputBatch.of(outputs, chances, 1).first());
        assertEquals(10, GtOutputBatch.of(outputs, chances, 2).amount());
        assertEquals(2, GtOutputBatch.of(outputs, chances, 3).amount());
        assertEquals(1, GtOutputBatch.of(outputs, chances, 4).amount());
        assertEquals(2, batch.slots());
    }
}
