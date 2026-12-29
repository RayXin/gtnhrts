package com.gtnhrts.production.execution;

import com.gtnhrts.production.recipe.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TrialBatchTest {
    @Test void outputAlsoUsedAsAnInputCountsOnlyThisBatch() {
        var seed = ItemKey.of("example:seed");
        var recipe = new RecipeStep("seeds", RecipeStep.Kind.GT_MACHINE,"reactor",1,1,60,
                List.of(IngredientSpec.consumed(seed,1)),List.of(),false,seed,3,List.of());
        var stage = new ProductionPlan.PlannedStage(0,recipe,null,1,3,Map.of(seed,1),List.of());
        var before = Map.of(seed,5);
        assertEquals(3,TrialBatch.delivered(stage,seed,before,Map.of(seed,7)));
        assertTrue(TrialBatch.missing(stage,before,Map.of(seed,7)).isEmpty());
        assertEquals(Map.of(seed,1),TrialBatch.missing(stage,before,Map.of(seed,6)));
    }

    @Test void allGuaranteedReturnsAreRequiredInAdditionToMainProduct() {
        var full = ItemKey.of("example:full");
        var empty = ItemKey.of("example:empty");
        var output = ItemKey.of("example:plastic");
        var recipe = new RecipeStep("plastic",RecipeStep.Kind.GT_MACHINE,"reactor",1,1,60,
                List.of(IngredientSpec.consumed(full,3)),List.of(),false,output,2,
                List.of(new RecipeStep.ItemAmount(empty,3)));
        var stage = new ProductionPlan.PlannedStage(0,recipe,null,1,2,Map.of(full,3),List.of());
        var before = Map.of(full,3,empty,2,output,1);
        assertEquals(Map.of(empty,1),TrialBatch.missing(stage,before,Map.of(empty,4,output,3)));
        assertEquals(Map.of(output,1),TrialBatch.missing(stage,before,Map.of(empty,5,output,2)));
        assertEquals(Map.of(),TrialBatch.missing(stage,before,Map.of(empty,5,output,3)));
    }
}
