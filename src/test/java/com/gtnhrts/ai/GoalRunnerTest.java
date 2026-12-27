package com.gtnhrts.ai;

import com.gtnhrts.production.recipe.ItemKey;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GoalRunnerTest {
    @Test void choosesAnEntireQuestBranchFromInventoryStorageOrKnownSources() {
        var sulfur = ItemKey.of("test:sulfur");
        var pyrite = ItemKey.of("test:pyrite");
        var vein = ItemKey.of("test:vein");
        var groups = List.of(List.of(new GoalRunner.Need(sulfur, "", 128, false),
                new GoalRunner.Need(pyrite, "", 64, false)), List.of(new GoalRunner.Need(vein, "", 32, false)));
        var partial = Map.of(sulfur, 128, pyrite, 63);
        assertEquals(1, GoalRunner.chooseGroup(groups, partial, Map.of(vein, 32), List.of()));
        var mine = new GoalRunner.Source(vein, null, null, (game, need) -> null);
        assertEquals(1, GoalRunner.chooseGroup(groups, partial, partial, List.of(mine)));
        assertEquals(0, GoalRunner.chooseGroup(groups, Map.of(sulfur, 128, pyrite, 64), Map.of(vein, 32), List.of(mine)));
    }

    @Test void aCraftingTaskRequiresNewItemsEvenWhenTheyAreAlreadyInTheBag() {
        var plate = ItemKey.of("test:plate");
        var groups = List.of(List.of(new GoalRunner.Need(plate, "", 1, true)),
                List.of(new GoalRunner.Need(plate, "", 1, false)));
        assertEquals(1, GoalRunner.chooseGroup(groups, Map.of(plate, 1), Map.of(), List.of()));
    }

    @Test void onlySubstitutesOreWhenLookingForItsSmeltedOutput() {
        var raw = ItemKey.of("ore:limonite");
        var iron = ItemKey.of("minecraft:iron_ingot");
        var mine = new GoalRunner.Source(raw, iron, null, (mc, n) -> null);
        var ingots = new GoalRunner.Need(iron, "", 12, true);
        assertTrue(mine.supplies(new GoalRunner.Need(raw, "", 12, false), false));
        assertFalse(mine.supplies(ingots, false));
        assertTrue(mine.supplies(ingots, true));
        assertFalse(mine.supplies(new GoalRunner.Need(ItemKey.of("minecraft:gold_ingot"), "", 12, false), true));
    }

    @Test void questMayIgnoreToolMaterialWithoutConfusingDifferentTools() {
        var flint = ItemKey.of("TConstruct:pickaxe#tic=3,0,0");
        var cobalt = ItemKey.of("TConstruct:pickaxe#tic=10,2,2");
        var shovel = ItemKey.of("TConstruct:shovel#tic=3,0");
        var stock = Map.of(cobalt, 1, shovel, 1);
        assertEquals(0, new GoalRunner.Need(flint, "", 1, false).count(stock));
        assertEquals(1, new GoalRunner.Need(flint, "", 1, false, true).count(stock));
        var ethylene = ItemKey.of("IC2:itemFluidCell#fluid=ethylene");
        assertFalse(new GoalRunner.Need(ethylene, "", 1, false, true)
                .matches(ItemKey.of("IC2:itemFluidCell#fluid=water")));
    }

    @Test void countsSubstitutesForQuestOnceEach() {
        var oak = new ItemKey("minecraft:log", 0, "Oak", Set.of("logWood"));
        var spruce = new ItemKey("minecraft:log", 1, "Spruce", Set.of("logWood"));
        var logs = new GoalRunner.Need(oak, "logWood", 10, false);
        assertEquals(10, logs.count(Map.of(oak, 4, spruce, 6, ItemKey.of("minecraft:planks"), 64)));
    }
}
