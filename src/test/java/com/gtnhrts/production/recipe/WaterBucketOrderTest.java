package com.gtnhrts.production.recipe;

import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.WorldStation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WaterBucketOrderTest {
    private final ItemKey unfired = ItemKey.of("test:unfired_bucket");
    private final ItemKey paper = ItemKey.of("minecraft:paper");
    private final ItemKey pulp = ItemKey.of("test:pulp");
    private final ItemKey full = ItemKey.of("IguanaTweaksTConstruct:clayBucketWater");
    private final ItemKey empty = ItemKey.of("IguanaTweaksTConstruct:clayBucketFired");
    private final RecipeStep fill = new RecipeStep("water:clay_bucket", RecipeStep.Kind.WATER_FILL,
            "gtnhrts:water_source", 0, -1, 1, List.of(IngredientSpec.consumed(empty, 1)), List.of(),
            false, full, 1, List.of());

    private ProductionPlan plan(Map<ItemKey, Integer> stock, boolean returnsBucket) {
        RecipeStep craft = new RecipeStep("craft:paper", RecipeStep.Kind.CRAFTING_3X3,
                "vanilla:crafting_table", 0, -1, 1,
                List.of(IngredientSpec.consumed(pulp, 8), IngredientSpec.consumed(full, 1)),
                List.of(), false, paper, 2, returnsBucket ? List.of(new RecipeStep.ItemAmount(empty, 1)) : List.of());
        RecipeStep fire = new RecipeStep("fire:bucket", RecipeStep.Kind.SMELTING, "vanilla:furnace", 0, -1, 200,
                List.of(IngredientSpec.consumed(unfired, 1)), List.of(), false, empty, 1, List.of());
        List<WorldStation> stations = List.of(WorldStation.craftingStation(new BlockPos3(0, 64, 0), "工作台"),
                WorldStation.waterSource(new BlockPos3(2, 64, 0)), WorldStation.vanillaFurnace(new BlockPos3(3, 64, 0)));
        List<RecipeStep> recipes = stock.containsKey(unfired) ? List.of(craft, fill, fire) : List.of(craft, fill);
        Map<String, String> pins = new java.util.HashMap<>();
        pins.put(ProductionQueue.MANUAL_TREE_KEY, "1");
        for (RecipeStep recipe : recipes) pins.put(recipe.primaryOutput.canonicalKey(), PinnedRecipeSpec.encode(recipe));
        return ProductionPlanner.plan(paper, 32, true, stock, stations,
                key -> recipes.stream().filter(r -> r.primaryOutput.equals(key)).toList(), pins);
    }

    @Test
    void reusesAvailableBucketRatherThanCraftingAnotherMaterial() {
        var ironBucket = ItemKey.of("minecraft:bucket");
        var waterBucket = ItemKey.of("minecraft:water_bucket");
        var iron = ItemKey.of("minecraft:iron_ingot");
        var recipes = new java.util.ArrayList<RecipeStep>();
        recipes.add(fill);
        recipes.add(new RecipeStep("water:bucket", RecipeStep.Kind.WATER_FILL, "gtnhrts:water_source", 0, -1, 1,
                List.of(IngredientSpec.consumed(ironBucket, 1)), List.of(), false, waterBucket, 1, List.of()));
        recipes.add(new RecipeStep("craft:bucket", RecipeStep.Kind.CRAFTING_3X3, "vanilla:crafting_table", 0, -1, 1,
                List.of(IngredientSpec.consumed(iron, 3)), List.of(), false, ironBucket, 1, List.of()));
        for (var bucket : List.of(waterBucket, full)) {
            recipes.add(new RecipeStep("craft:" + bucket.registryId, RecipeStep.Kind.CRAFTING_3X3,
                    "vanilla:crafting_table", 0, -1, 1, List.of(IngredientSpec.consumed(pulp, 8),
                    IngredientSpec.consumed(bucket, 1)), List.of(), false, paper, 2,
                    List.of(new RecipeStep.ItemAmount(bucket == full ? empty : ironBucket, 1))));
        }
        var stations = List.of(WorldStation.craftingStation(new BlockPos3(0, 64, 0), "工作台"),
                WorldStation.waterSource(new BlockPos3(2, 64, 0)));
        var source = new IRecipeSource() {
            public List<RecipeStep> findRecipesProducing(ItemKey key) {
                return recipes.stream().filter(r -> r.primaryOutput.equals(key)).toList();
            }

            public ReachabilityMap computeReachability(Map<ItemKey, Integer> stock, List<WorldStation> stations) {
                // 黏土桶从零烧制的路径更长，现有一个空桶可直接打水。
                var current = Map.of(pulp.canonicalKey(), 0, iron.canonicalKey(), 0, empty.canonicalKey(), 0,
                        ironBucket.canonicalKey(), 1, waterBucket.canonicalKey(), 2, full.canonicalKey(), 1,
                        paper.canonicalKey(), 2);
                var intrinsic = Map.of(paper.canonicalKey(), 2, waterBucket.canonicalKey(), 2, full.canonicalKey(), 4);
                return new ReachabilityMap(current, Map.of(), intrinsic, Map.of());
            }
        };
        var plan = ProductionPlanner.plan(paper, 16, Map.of(pulp, 64, iron, 38, empty, 1), stations, source);
        assertTrue(plan.success, plan.summary);
        assertEquals(1, plan.baseResourcesUsed.get(empty), plan.baseResourcesUsed.toString());
        assertFalse(plan.baseResourcesUsed.containsKey(iron));
    }

    @Test
    void furnaceOnlyNeedsToMakeTheFirstBucket() {
        ProductionPlan plan = plan(Map.of(pulp, 128, unfired, 1), true);
        assertTrue(plan.success, plan.summary);
        assertEquals(1, plan.stages.stream().filter(s -> s.recipe.kind == RecipeStep.Kind.SMELTING)
                .mapToInt(s -> s.batches).sum());
    }

    @Test
    void manualTreeSeparatesWaterUsesFromPhysicalBucketShortage() {
        ProductionPlan plan = plan(Map.of(pulp, 128), true);
        assertFalse(plan.success);
        RecipeTreeNode water = plan.rootTree.children.stream().filter(n -> n.item.equals(full)).findFirst().orElseThrow();
        assertEquals(16, water.batches);
        assertEquals(1, water.children.get(0).requiredCount);
        assertEquals(1, plan.missing.stream().filter(m -> m.item.equals(empty)).findFirst().orElseThrow().missingCount);
        ProductionPlan consumed = plan(Map.of(pulp, 128), false);
        assertEquals(16, consumed.missing.stream().filter(m -> m.item.equals(empty)).findFirst().orElseThrow().missingCount);
    }

    @Test
    void onePhysicalBucketCanBeRefilledSixteenTimes() {
        ProductionPlan plan = plan(Map.of(pulp, 128, empty, 1), true);
        assertTrue(plan.success, plan.summary);
        assertEquals(1, plan.baseResourcesUsed.get(empty));
        assertEquals(16, plan.stages.stream().filter(s -> s.recipe.kind == RecipeStep.Kind.WATER_FILL)
                .mapToInt(s -> s.batches).sum());
        RecipeTreeNode water = plan.rootTree.children.stream().filter(n -> n.item.equals(full)).findFirst().orElseThrow();
        assertEquals(16, water.batches);
        assertEquals(1, water.children.get(0).requiredCount);
        ProductionPlan shortPulp = plan(Map.of(full, 1), true);
        assertFalse(shortPulp.success);
        assertTrue(shortPulp.missing.stream().noneMatch(m -> m.item.equals(empty)), shortPulp.summary);
    }
}
