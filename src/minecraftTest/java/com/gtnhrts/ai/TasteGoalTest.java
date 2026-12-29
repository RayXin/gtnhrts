package com.gtnhrts.ai;

import com.gtnhrts.compat.SpiceHistory.Score;
import com.gtnhrts.production.recipe.IngredientSpec;
import com.gtnhrts.production.recipe.ItemKey;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TasteGoalTest {
    @Test void requiresOneServingAndPermanentCreditForThisFood() {
        var before=new Score(11,28);
        var after=new Score(12,31);
        assertFalse(TasteGoal.verified(before,before,false,4,3));
        assertFalse(TasteGoal.verified(before,after,true,4,4));
        assertFalse(TasteGoal.verified(before,after,false,4,3));
        assertFalse(TasteGoal.verified(before,new Score(12,28),true,4,3));
        assertFalse(TasteGoal.verified(before,new Score(13,34),true,4,3));
        assertFalse(TasteGoal.verified(before,after,true,4,2));
        assertTrue(TasteGoal.verified(before,after,true,4,3));
    }

    @Test void cannotSpendOneRemainingIngredientTwiceOrCraftAnAbsentPan() {
        var dough=ItemKey.of("test:dough");
        var pan=ItemKey.of("test:pan");
        var crust=new IngredientSpec(List.of(dough),1,false,false,0,"");
        var tool=new IngredientSpec(List.of(pan),1,true,false,0,"");
        var recipe=List.of(crust,tool,crust);
        assertFalse(TasteGoal.stocked(recipe,Map.of(dough,1,pan,1)));
        assertFalse(TasteGoal.stocked(recipe,Map.of(dough,2)));
        assertTrue(TasteGoal.stocked(recipe,Map.of(dough,2,pan,1)));
    }
}
