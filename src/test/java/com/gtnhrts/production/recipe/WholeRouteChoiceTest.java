package com.gtnhrts.production.recipe;

import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.WorldStation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.gtnhrts.production.recipe.IngredientSpec.consumed;
import static org.junit.jupiter.api.Assertions.*;

class WholeRouteChoiceTest {
    private static final ItemKey PRODUCT = ItemKey.of("test:assembly");
    private static final ItemKey LOG = tagged("minecraft:log", "logWood");
    private static final ItemKey PLANK = tagged("minecraft:planks", "plankWood");
    private static final ItemKey PULP = tagged("gt:wood_pulp", "dustWood");
    private static final ItemKey BOARD = tagged("gt:compressed_board", "plateWood");
    private static final ItemKey STICK = tagged("minecraft:stick", "stickWood");
    private static final ItemKey SAW = ItemKey.of("gregtech:gt.metatool.01", 12, "Saw");
    private static final ItemKey ONE_USE = ItemKey.of("gregtech:gt.ggfab.d1", 1, "Single Use Saw");
    private static final ItemKey INGOT = tagged("minecraft:iron_ingot", "ingotIron");
    private static final ItemKey BLOCK = tagged("minecraft:iron_block", "blockIron");
    private static final ItemKey DUST = tagged("gt:iron_dust", "dustIron");
    private final Map<ItemKey, List<RecipeStep>> recipes = new LinkedHashMap<>();
    private final IRecipeSource source = key -> recipes.getOrDefault(key, List.of());
    private final List<WorldStation> stations = new ArrayList<>();

    private static ItemKey tagged(String id, String tag) {
        return new ItemKey(id, 0, id, Set.of(tag));
    }

    private RecipeStep add(String id, String machine, ItemKey target, int amount, IngredientSpec... inputs) {
        boolean grid = machine.isEmpty();
        String map = grid ? "vanilla:crafting_table" : "gt.recipe." + machine;
        if (!grid && stations.stream().noneMatch(st -> st.machineId.equals(map))) {
            stations.add(WorldStation.gtMachine(new BlockPos3(stations.size(), 64, 0), map, machine, 2, 101, -1));
        }
        var recipe = new RecipeStep(id, grid ? RecipeStep.Kind.CRAFTING_2X2 : RecipeStep.Kind.GT_MACHINE, map,
                grid ? 0 : 1, -1, grid ? 1 : 60, List.of(inputs), List.of(), false, target, amount, List.of());
        recipes.computeIfAbsent(target, ignored -> new ArrayList<>()).add(recipe);
        return recipe;
    }

    private ProductionPlan plan(ItemKey target, int count, Map<ItemKey, Integer> stock) {
        return ProductionPlanner.plan(target, count, true, stock, stations, source, Map.of(), null, null);
    }

    private static List<String> ids(ProductionPlan plan) {
        assertTrue(plan.success, plan.summary);
        return plan.stages.stream().map(s -> s.recipe.recipeId).toList();
    }

    @Test void smeltsOreLotsTogetherForOneIngotOrder() {
        var magnetite = tagged("test:magnetite", "rawOreMagnetite");
        var limonite = tagged("test:yellow_limonite", "rawOreYellowLimonite");
        for (var ore : List.of(magnetite, limonite)) {
            var step = new RecipeStep("smelt-" + ore.registryId, RecipeStep.Kind.SMELTING, "vanilla:furnace",
                    0, -1, 200, List.of(consumed(ore, 1)), List.of(), false, INGOT, 1, List.of());
            recipes.computeIfAbsent(INGOT, ignored -> new ArrayList<>()).add(step);
        }
        stations.add(WorldStation.gtMachine(new BlockPos3(0, 64, 0), "gt.recipe.furnace", "LV", 1, 261, -1));
        assertTrue(plan(INGOT, 25, Map.of(limonite, 25)).success);
        var result = plan(INGOT, 35, Map.of(limonite, 25, magnetite, 10));
        assertTrue(result.success, result.summary);
        assertEquals(35, result.stages.stream().mapToInt(stage -> stage.expectedOutputCount).sum());
        var shortPlan = plan(INGOT, 36, Map.of(limonite, 25, magnetite, 10));
        assertFalse(shortPlan.success);
        assertEquals(1, shortPlan.missing.size(), shortPlan.summary);
        assertEquals(1, shortPlan.missing.get(0).missingCount, shortPlan.summary);
        add("part", "", PRODUCT, 1, consumed(INGOT, 2));
        var nested = plan(PRODUCT, 2, Map.of(limonite, 2, magnetite, 2));
        assertTrue(nested.success, nested.summary);
        assertEquals(4, nested.stages.stream().filter(stage -> stage.recipe.primaryOutput.equals(INGOT))
                .mapToInt(stage -> stage.expectedOutputCount).sum());
        var pinned = PinnedRecipeSpec.encode(recipes.get(INGOT).get(0));
        assertFalse(ProductionPlanner.plan(INGOT, 35, true, Map.of(limonite, 25, magnetite, 10), stations, source,
                Map.of(INGOT.canonicalKey(), pinned), null, null).success);
        add("double", "orewasher", INGOT, 2, consumed(limonite, 1));
        assertEquals(List.of("double"), ids(plan(INGOT, 35, Map.of(limonite, 25, magnetite, 10))));
    }

    @Test void combinesMaceratedOreLotsWithoutCountingTheSameRawOreTwice() {
        var raw = tagged("test:iron", "rawOreIron");
        var banded = tagged("test:banded", "rawOreBandedIron");
        var crushed = tagged("test:crushed_iron", "crushedIron");
        var red = tagged("test:crushed_banded", "crushedBandedIron");
        for (var ore : List.of(raw, banded, crushed, red)) {
            recipes.computeIfAbsent(INGOT, ignored -> new ArrayList<>()).add(
                    new RecipeStep("smelt-" + ore.registryId, RecipeStep.Kind.SMELTING, "vanilla:furnace",
                            0, -1, 200, List.of(consumed(ore, 1)), List.of(), false, INGOT, 1, List.of()));
        }
        stations.add(WorldStation.gtMachine(new BlockPos3(0, 64, 0), "gt.recipe.furnace", "LV", 1, 261, -1));
        add("grind-iron", "macerator", crushed, 2, consumed(raw, 1));
        add("grind-banded", "macerator", red, 2, consumed(banded, 1));
        var ores = Map.of(banded, 5, raw, 2);
        var mixed = plan(INGOT, 14, ores);
        assertTrue(mixed.success, mixed.summary);
        assertEquals(Map.of("grind-banded", 5, "smelt-test:crushed_banded", 10, "grind-iron", 2, "smelt-test:crushed_iron", 4),
                mixed.stages.stream().collect(java.util.stream.Collectors.toMap(s -> s.recipe.recipeId, s -> s.batches)));
        var more = plan(INGOT, 16, ores);
        assertFalse(more.success);
        assertEquals(1, more.missing.size(), more.summary);
        assertEquals(1, more.missing.get(0).missingCount, more.summary);
        assertTrue(plan(INGOT, 14, Map.of(banded, 5, raw, 1, crushed, 2)).success);
        stations.removeIf(s -> s.machineId.equals("gt.recipe.macerator"));
        assertFalse(plan(INGOT, 14, ores).success);
        assertTrue(plan(INGOT, 7, ores).success);
    }

    @Test void favorsTheSpareCrushedOreEvenWhenOnlyOneIsNeeded() {
        var raw = tagged("test:iron", "rawOreIron");
        var crushed = tagged("test:crushed_iron", "crushedIron");
        add("hammer", "", crushed, 1, consumed(raw, 1));
        add("grind", "macerator", crushed, 2, consumed(raw, 1));
        add("melt", "furnace", INGOT, 1, consumed(crushed, 1));
        assertEquals(List.of("grind"), ids(plan(crushed, 1, Map.of(raw, 1))));
        assertEquals(List.of("grind", "melt"), ids(plan(INGOT, 1, Map.of(raw, 1))));
        assertEquals(List.of("melt"), ids(plan(INGOT, 1, Map.of(raw, 1, crushed, 1))));
        stations.removeIf(s -> s.machineId.equals("gt.recipe.macerator"));
        assertEquals(List.of("hammer", "melt"), ids(plan(INGOT, 1, Map.of(raw, 1))));
    }

    @Test void followsTheRealIronRoutesAcrossCrushingImpureDustAndNuggets() {
        var raw = tagged("test:iron", "rawOreIron");
        var banded = tagged("test:banded", "rawOreBandedIron");
        var crushed = tagged("test:crushed_iron", "crushedIron");
        var red = tagged("test:crushed_banded", "crushedBandedIron");
        var dust = tagged("test:impure", "dustImpureIron");
        var nugget = tagged("test:nugget", "nuggetIron");
        var mold = ItemKey.of("test:mold");
        stations.add(WorldStation.gtMachine(new BlockPos3(0, 64, 0), "gt.recipe.furnace", "LV", 1, 261, -1));
        for (var ore : List.of(raw, banded, red, dust, crushed)) {
            var target = ore == crushed ? nugget : INGOT;
            recipes.computeIfAbsent(target, ignored -> new ArrayList<>()).add(
                    new RecipeStep("smelt-" + ore.registryId, RecipeStep.Kind.SMELTING, "vanilla:furnace",
                            0, -1, 200, List.of(consumed(ore, 1)), List.of(), false, target, ore == crushed ? 10 : 1, List.of()));
        }
        add("grind-iron", "macerator", crushed, 2, consumed(raw, 1));
        add("grind-banded", "macerator", red, 2, consumed(banded, 1));
        add("grind-twice", "macerator", dust, 1,
                IngredientSpec.consumedAny(List.of(tagged("ic2:ore", "crushedIron"), crushed), 1, "crushedIron"));
        add("cast", "alloysmelter", INGOT, 1, consumed(nugget, 9), IngredientSpec.nonConsumedCatalyst(mold));
        var mixed = plan(INGOT, 14, Map.of(banded, 5, raw, 1, crushed, 2));
        assertTrue(ids(mixed).contains("grind-twice"));
        assertFalse(plan(INGOT, 20, Map.of(banded, 5, raw, 3, crushed, 3)).success);
        var cast = plan(INGOT, 21, Map.of(banded, 5, raw, 5, mold, 1));
        assertTrue(ids(cast).contains("cast"));
    }

    private RecipeStep wood() {
        add("wood", "", PLANK, 2, consumed(LOG, 1), IngredientSpec.tool(List.of(SAW), "saw"));
        add("craft-saw", "", SAW, 1, consumed(INGOT, 4));
        add("pulp", "macerator", PULP, 6, consumed(LOG, 1));
        add("board", "compressor", BOARD, 1, consumed(PULP, 4));
        add("grid", "", STICK, 2, consumed(PLANK, 2));
        var alternative = add("lathe", "lathe", STICK, 2, consumed(BOARD, 1));
        add("assembly", "", PRODUCT, 1, consumed(STICK, 2));
        return alternative;
    }

    @Test void nestedSticksUseTheSameShortRouteAsTheStandaloneOrderAndPreview() {
        wood();
        var stock = Map.of(LOG, 64, INGOT, 4, SAW.withCraftUses(64), 1);
        assertEquals(List.of("wood", "grid"), ids(plan(STICK, 2, stock)));
        for (int pass = 0; pass < 2; pass++) {
            var preview = new ArrayList<ProductionPlan>();
            var order = ProductionPlanner.planWithPreview(PRODUCT, 1, true, stock, stations,
                    source, Map.of(), null, null, preview::add, () -> false);
            assertEquals(List.of("wood", "grid", "assembly"), ids(order));
            assertEquals(Map.of(LOG, 1), order.baseResourcesUsed);
            assertEquals("grid", preview.get(0).rootTree.children.get(0).recipe.recipeId);
            Collections.reverse(recipes.get(STICK));
        }
    }

    @Test void pinnedOrOnlyAvailableWoodPulpRouteRemainsUsable() {
        var lathe = wood();
        var pins = Map.of(STICK.canonicalKey(), PinnedRecipeSpec.encodeIndexedChoice(lathe));
        var chosen = ProductionPlanner.plan(PRODUCT, 1, true, Map.of(LOG, 1, SAW, 1), stations, source, pins);
        assertEquals(List.of("pulp", "board", "lathe", "assembly"), ids(chosen));
        assertEquals(ids(chosen), ids(plan(PRODUCT, 1, Map.of(LOG, 1))));
    }

    @Test void largeOrdersHonorTheChosenSawRouteAndAllowPulpWhenWoodIsLimited() {
        wood();
        var stock = Map.of(LOG, 64, INGOT, 4, SAW.withCraftUses(64), 1);
        var grid = recipes.get(STICK).stream().filter(r -> r.recipeId.equals("grid")).findFirst().orElseThrow();
        var pins = Map.of(STICK.canonicalKey(), PinnedRecipeSpec.encodeIndexedChoice(grid));
        var preview = new ArrayList<ProductionPlan>();
        var large = ProductionPlanner.planWithPreview(PRODUCT, 16, true, stock, stations, source,
                pins, null, null, preview::add, () -> false);
        assertEquals(Map.of(LOG, 16), large.baseResourcesUsed);
        assertTrue(ids(large).contains("grid"));
        assertEquals("grid", preview.get(0).rootTree.children.get(0).recipe.recipeId);
        var limited = ProductionPlanner.planWithPreview(PRODUCT, 16, true, Map.of(LOG, 11, SAW.withCraftUses(64), 1),
                stations, source, Map.of(), null, null, null, () -> false);
        assertEquals(Map.of(LOG, 11), limited.baseResourcesUsed);
        assertTrue(ids(limited).contains("lathe"));
    }

    @Test void largeOrdersCanUseTheMoreMaterialEfficientPulpChain() {
        wood();
        var stock = Map.of(LOG, 64, INGOT, 4, SAW.withCraftUses(64), 1);
        var large = plan(PRODUCT, 16, stock);
        assertEquals(Map.of(LOG, 11), large.baseResourcesUsed);
        assertTrue(ids(large).contains("lathe"));
    }

    @Test void preferDirectUnpackingButKeepGrindingAsARealFallback() {
        var unpack = add("unpack", "", INGOT, 9, consumed(BLOCK, 1));
        add("grind", "macerator", DUST, 9, consumed(BLOCK, 1));
        add("smelt", "furnace", INGOT, 1, consumed(DUST, 1));
        add("assembly", "", PRODUCT, 1, consumed(INGOT, 1));
        assertEquals(List.of("unpack", "assembly"), ids(plan(PRODUCT, 9, Map.of(BLOCK, 1))));
        recipes.get(INGOT).remove(unpack);
        assertEquals(List.of("grind", "smelt", "assembly"), ids(plan(PRODUCT, 9, Map.of(BLOCK, 1))));
    }

    @Test void earlierBranchCanSaveMaterialForTheRestOfTheOrder() {
        var spare = ItemKey.of("test:spare");
        var casing = ItemKey.of("test:casing");
        add("assembly", "", PRODUCT, 1, consumed(PLANK, 1), consumed(casing, 1));
        add("common", "", PLANK, 1, consumed(LOG, 1));
        add("spare", "", PLANK, 1, consumed(spare, 2));
        add("short", "", casing, 1, consumed(LOG, 1));
        add("expensive", "", casing, 1, consumed(INGOT, 12));
        var order = plan(PRODUCT, 1, Map.of(LOG, 1, spare, 2, INGOT, 12));
        assertEquals(List.of("spare", "short", "assembly"), ids(order));
        assertEquals(Map.of(LOG, 1, spare, 2), order.baseResourcesUsed);
        assertEquals(Set.of(0, 1), order.stages.get(2).dependsOn);
    }

    @Test void avoidDisposableToolsInTheMiddleOfAChainButRespectExplicitSelection() {
        add("assembly", "", PRODUCT, 1, consumed(PLANK, 1));
        add("durable", "", PLANK, 1, consumed(LOG, 1), IngredientSpec.tool(List.of(SAW), "Saw"));
        var single = add("single", "", PLANK, 1, consumed(LOG, 1), consumed(ONE_USE, 1));
        add("make-saw", "", SAW, 1, consumed(INGOT, 2));
        var stock = Map.of(LOG, 1, ONE_USE, 1, INGOT, 2);
        assertEquals(List.of("make-saw", "durable", "assembly"), ids(plan(PRODUCT, 1, stock)));
        var pins = Map.of(PLANK.canonicalKey(), PinnedRecipeSpec.encodeIndexedChoice(single));
        assertEquals(List.of("single", "assembly"), ids(ProductionPlanner.plan(PRODUCT, 1, true,
                stock, stations, source, pins)));
        assertEquals(List.of("single", "assembly"), ids(plan(PRODUCT, 1, Map.of(LOG, 1, ONE_USE, 1))));
    }

    @Test void betterUpstreamRouteIsComparedInTheShortagePreview() {
        var holder = ItemKey.of("test:holder");
        var ordinary = ItemKey.of("test:metal");
        var costly = ItemKey.of("test:expensive_material");
        add("assembly", "", PRODUCT, 1, consumed(holder, 1));
        add("direct", "", holder, 1, consumed(ordinary, 2));
        add("indirect", "", holder, 1, consumed(PLANK, 1));
        add("expensive", "", PLANK, 1, consumed(costly, 10));
        var blocked = plan(PRODUCT, 1, Map.of());
        assertFalse(blocked.success);
        assertEquals(2, blocked.missing.get(0).missingCount);
        assertEquals(ordinary, blocked.missing.get(0).item);
        assertEquals(List.of("direct", "assembly"), ids(plan(PRODUCT, 1, Map.of(ordinary, 2, costly, 10))));
    }

    @Test void noExtraProcessingJustBecauseOneRawItemIsCheaperThanTwoReadyParts() {
        var insert = ItemKey.of("test:insert");
        var cover = ItemKey.of("test:cover");
        add("insert", "", insert, 1, consumed(INGOT, 1));
        add("detour", "", cover, 1, consumed(insert, 1));
        add("ready", "", cover, 1, consumed(PLANK, 2));
        add("assembly", "", PRODUCT, 1, consumed(cover, 1));
        var stock = Map.of(INGOT, 1, PLANK, 2);
        var preview = new ArrayList<ProductionPlan>();
        var order = ProductionPlanner.planWithPreview(PRODUCT, 1, true, stock, stations,
                source, Map.of(), null, null, preview::add, () -> false);
        assertEquals(List.of("ready", "assembly"), ids(order));
        assertEquals("ready", preview.get(0).rootTree.children.get(0).recipe.recipeId);
        assertEquals(List.of("ready"), ids(plan(cover, 1, stock)));
    }

    @Test void restockingADurableSawCanReplaceAnAutomaticSingleUseRoute() {
        add("assembly", "", PRODUCT, 1, consumed(PLANK, 1));
        add("durable", "", PLANK, 1, consumed(LOG, 1), IngredientSpec.tool(List.of(SAW), "Saw"));
        add("single", "", PLANK, 1, consumed(LOG, 1), consumed(ONE_USE, 1));
        var old = plan(PRODUCT, 1, Map.of(LOG, 1, ONE_USE, 1));
        assertEquals(List.of("single", "assembly"), ids(old));
        var hints = new RefillRoutes();
        var choices = new LinkedHashMap<String, String>();
        PlanDiagnostics.collectDiagnosticGuidedPins(old.rootTree, choices);
        hints.remember(PRODUCT, 1, Map.of(), choices, old.baseResourcesUsed, stations,
                PlanDiagnostics.replaySource(old.rootTree));
        var guided = new IRecipeSource() {
            @Override public List<RecipeStep> findRecipesProducing(ItemKey key) {
                return source.findRecipesProducing(key);
            }
            @Override public RefillRoutes refillRoutes() { return hints; }
        };
        var stock = Map.of(LOG, 1, SAW, 1, ONE_USE, 1);
        var order = ProductionPlanner.plan(PRODUCT, 1, true, stock, stations, guided, Map.of(), null, null);
        assertEquals(List.of("durable", "assembly"), ids(order));
        assertEquals(Map.of(LOG, 1), order.baseResourcesUsed);
    }
}
