package com.gtnhrts.ai;

import com.gtnhrts.RtsConfig;
import com.gtnhrts.production.recipe.IngredientSpec;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.RecipeStep;
import com.gtnhrts.production.recipe.RecipeStep.ItemAmount;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.gtnhrts.ai.QuestRewards.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class QuestRewardsTest {
    private static final ItemKey PIPE = ItemKey.of("test:pipe");
    private static final ItemKey PISTON = ItemKey.of("test:piston");
    private static final ItemKey GLASS = ItemKey.of("minecraft:glass");
    private static final ItemKey EXTRACTOR = ItemKey.of("test:extractor");
    private static final GoalRunner.Need CRAFT = new GoalRunner.Need(EXTRACTOR, "", 1, true);
    private static final GoalRunner.Need DETECT = new GoalRunner.Need(GLASS, "", 6, false);
    private static final RecipeStep RECIPE = recipe(IngredientSpec.consumed(PIPE, 6),
            IngredientSpec.consumed(PISTON, 1), IngredientSpec.tool(List.of(GLASS), "tool"));

    private static RecipeStep recipe(IngredientSpec... inputs) {
        return new RecipeStep("extractor", RecipeStep.Kind.CRAFTING_3X3, "vanilla:crafting_table",
                0, -1, 1, List.of(inputs), List.of(), false, EXTRACTOR, 1, List.of());
    }

    @Test void fullAccessCannotEnableRewardsAndTheStepCanOnlyVeto() {
        boolean access = RtsConfig.fullAccess, rewards = RtsConfig.autoClaimBestRewards;
        try {
            RtsConfig.fullAccess = true;
            RtsConfig.autoClaimBestRewards = false;
            assertFalse(TechnologyGoal.canClaimRewards(true));
            RtsConfig.fullAccess = false;
            RtsConfig.autoClaimBestRewards = true;
            assertTrue(TechnologyGoal.canClaimRewards(true));
            assertFalse(TechnologyGoal.canClaimRewards(false));
            RtsConfig.autoClaimBestRewards = false;
            assertFalse(TechnologyGoal.canClaimRewards(true));
        } finally {
            RtsConfig.autoClaimBestRewards = rewards;
            RtsConfig.fullAccess = access;
        }
    }

    @Test void comparesOnlyTheUsefulAmountAndNeverBreaksATie() {
        var choices = List.of(new ItemAmount(GLASS, 4), new ItemAmount(GLASS, 16));
        assertEquals(1, QuestRewards.best(choices, List.of(DETECT), Map.of(), k -> List.of()));
        assertEquals(-1, QuestRewards.best(choices, List.of(DETECT), Map.of(GLASS, 2), k -> List.of()));
        assertEquals(-1, QuestRewards.best(choices, List.of(DETECT), Map.of(GLASS, 6), k -> List.of()));
        assertEquals(-1, QuestRewards.best(choices, List.of(), Map.of(), k -> List.of()));
    }

    @Test void prefersDetectionThenShortCraftingMaterialsButNotToolsOrFinishedMachines() {
        var choices = List.of(new ItemAmount(EXTRACTOR, 1), new ItemAmount(PIPE, 6),
                new ItemAmount(GLASS, 1), new ItemAmount(PISTON, 1));
        var stock = Map.of(PIPE, 2);
        assertEquals(2, QuestRewards.best(choices, List.of(DETECT, CRAFT), stock, k -> List.of(RECIPE)));
        assertEquals(1, QuestRewards.best(choices, List.of(CRAFT), stock, k -> List.of(RECIPE)));
        assertEquals(-1, QuestRewards.best(choices, List.of(CRAFT), Map.of(PIPE, 5), k -> List.of(RECIPE)));
        assertEquals(-1, QuestRewards.best(choices, List.of(CRAFT), Map.of(PIPE, 6, PISTON, 1), k -> List.of(RECIPE)));
        assertEquals(-1, QuestRewards.best(choices, List.of(CRAFT), stock, k -> List.of()));
    }

    @Test void leavesChoicesAloneWhenAnotherRecipeOrStockedSubstituteWorks() {
        var choices = List.of(new ItemAmount(PIPE, 6), new ItemAmount(GLASS, 1));
        var alternate = recipe(IngredientSpec.consumed(PISTON, 1));
        var acceptsEither = recipe(IngredientSpec.consumedAny(List.of(PIPE, PISTON), 2, "parts"));
        assertEquals(-1, QuestRewards.best(choices, List.of(CRAFT), Map.of(), k -> List.of(RECIPE, alternate)));
        assertEquals(-1, QuestRewards.best(choices, List.of(CRAFT), Map.of(PISTON, 2), k -> List.of(acceptsEither)));
    }

    @Test void aTiedDetectionStaysUnclaimedEvenWhenACraftingOptionExists() {
        var choices = List.of(new ItemAmount(GLASS, 1), new ItemAmount(GLASS, 8), new ItemAmount(PIPE, 6));
        assertEquals(-1, QuestRewards.best(choices, List.of(DETECT, CRAFT), Map.of(GLASS, 5), k -> List.of(RECIPE)));
    }

    @Test void stockedOreEquivalentAvoidsSpendingAChoice() {
        var alternate = new ItemKey("test:clear", 0, "clear", java.util.Set.of("blockGlass"));
        var need = new GoalRunner.Need(GLASS, "blockGlass", 2, false);
        var choices = List.of(new ItemAmount(GLASS, 2), new ItemAmount(PIPE, 6));
        assertEquals(0, QuestRewards.best(choices, List.of(need), Map.of(alternate, 1), k -> List.of()));
        assertEquals(-1, QuestRewards.best(choices, List.of(need), Map.of(alternate, 2), k -> List.of()));
    }

    @Test void sendsOneSelectionAndClaimsOnlyAfterMatchingServerConfirmation() {
        var plan = new QuestRewards(7, 1, 3, "Fixed + glass");
        assertEquals(SKIP, plan.action(2, -1, 0));
        assertEquals(SELECT, plan.action(3, -1, 0));
        assertEquals(WAIT, plan.action(3, -1, 1));
        assertEquals(SKIP, plan.action(3, -1, 8));
        assertEquals(SKIP, plan.action(3, 0, 0));
        assertEquals(SKIP, plan.action(3, 0, 1));
        assertEquals(SKIP, plan.action(2, 1, 1));
        assertEquals(CLAIM, plan.action(3, 1, 1));
        assertEquals(CLAIM, new QuestRewards(-1, -1, 1, "Fixed").action(1, -1, 0));
    }
}
