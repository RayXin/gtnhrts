package com.gtnhrts.production.recipe;

import com.gtnhrts.ai.LiveQuestBook;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationType;
import com.gtnhrts.world.WorldStation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class WorkshopMaterialsTest {
    private static final ItemKey IRON = ItemKey.of("test:iron");
    private static final ItemKey STEEL = ItemKey.of("test:steel");
    private static final ItemKey COAL = ItemKey.of("test:coal");
    private static final ItemKey COKE = ItemKey.of("test:coke");
    private static final ItemKey PIPE = ItemKey.of("test:pipe");
    private static final ItemKey MOTOR = ItemKey.of("test:motor");
    private static final ItemKey PUMP = ItemKey.of("test:pump");

    private static RecipeStep craft(ItemKey input, int need, ItemKey output, int amount) {
        return new RecipeStep(output.canonicalKey(),RecipeStep.Kind.CRAFTING_2X2,"workbench",0,-1,1,
                List.of(IngredientSpec.consumed(input,need)),List.of(),false,output,amount,List.of());
    }

    @Test void agentCanPinTheActualRecipeAcrossReorderingButNotReplacePlayerChoices() {
        var cheap=craft(IRON,1,PIPE,2);
        var dear=craft(STEEL,1,PIPE,1);
        IRecipeSource source=k->List.of(dear,cheap);
        var base=new WorkshopPlan.Order(PIPE,4,Map.of());
        var chosen=base.withRoute(cheap.successfulRouteSignature(),source);
        var pin=ProductionQueue.lookupPinnedValue(chosen.pins(),PIPE);
        assertTrue(PinnedRecipeSpec.matchesExactRecipe(cheap,pin));
        assertFalse(PinnedRecipeSpec.matchesExactRecipe(dear,pin));
        assertTrue(base.pins().isEmpty());
        assertThrows(IllegalArgumentException.class,()->chosen.withRoute(dear.successfulRouteSignature(),source));
        assertThrows(IllegalArgumentException.class,()->base.withRoute(cheap.successfulRouteSignature(),k->List.of(dear)));
    }

    @Test void oreOnlyPrefersAnAvailableSmelteryAndKeepsPlayerSelections() {
        var ore=ItemKey.of("test:raw_iron");
        var molten=ItemKey.smelteryFluid("iron.molten");
        var melt=new RecipeStep("melt",RecipeStep.Kind.TIC_SMELTERY_MELT,"tconstruct:smeltery",0,-1,60,
                List.of(IngredientSpec.consumed(ore,1)),List.of(),false,molten,144,List.of());
        var cast=new RecipeStep("cast",RecipeStep.Kind.TIC_CASTING_TABLE,"tconstruct:casting_table",0,-1,40,
                List.of(IngredientSpec.consumed(molten,144)),List.of(),false,IRON,1,List.of());
        var ordinary=craft(ore,1,IRON,1);
        Map<ItemKey,List<RecipeStep>> recipes=Map.of(molten,List.of(melt),IRON,List.of(ordinary,cast));
        IRecipeSource source=k->recipes.getOrDefault(k,List.of());
        var pos=new BlockPos3(0,63,1);
        var stations=List.of(WorldStation.ticSmeltery(pos),
                WorldStation.ticCastingTable(new BlockPos3(1,63,1),pos,new BlockPos3(1,64,1)));
        var order=new WorkshopPlan.Order(IRON,2,Map.of(),ore);
        var planned=WorkshopPlan.compute(List.of(order),1,Map.of(ore,2),stations,source,null,pos,()->false);
        assertTrue(order.directCast(planned.plans().get(0)),planned.plans().get(0).summary);
        assertEquals(Map.of(ore,2),planned.supplied());
        var other=new WorkshopPlan.Order(IRON,2,Map.of(),COAL);
        assertFalse(other.usesRequestedMaterial(planned.plans().get(0)));
        var manual=new WorkshopPlan.Order(IRON,2,Map.of(IRON.canonicalKey(),PinnedRecipeSpec.encodeIndexedChoice(ordinary)),ore);
        var chosen=WorkshopPlan.compute(List.of(manual),1,Map.of(ore,2),stations,source,null,pos,()->false);
        assertEquals(ordinary.recipeId,chosen.plans().get(0).stages.get(0).recipe.recipeId);
        var noStation=WorkshopPlan.compute(List.of(order),1,Map.of(ore,2),List.of(),source,null,pos,()->false);
        assertEquals(ordinary.recipeId,noStation.plans().get(0).stages.get(0).recipe.recipeId);
    }

    @Test void wholeBatchCarriesAcrossOrdersWithoutBorrowingTheFirstDelivery() {
        var queue = new ProductionQueue();
        queue.addOrIncrement(MOTOR,null,1);
        queue.addOrIncrement(PUMP,null,1);
        var recipes = Map.of(PIPE,craft(IRON,1,PIPE,6),MOTOR,craft(PIPE,2,MOTOR,1),PUMP,craft(PIPE,4,PUMP,1));
        var initial = Map.of(IRON,1);
        queue.replanAll(initial,List.of(),key -> recipes.containsKey(key) ? List.of(recipes.get(key)) : List.of());
        var a = queue.getEntries().get(0).getLastPlan();
        var b = queue.getEntries().get(1).getLastPlan();
        assertTrue(a.success,a.summary);
        assertTrue(b.success,b.summary);
        assertEquals(Map.of(PIPE,4),ProductionQueue.surplus(a));
        assertEquals(Map.of(PIPE,4),b.baseResourcesUsed);
        assertTrue(ProductionQueue.surplus(b).isEmpty());
        assertEquals(Map.of(IRON,1),initial);
    }

    @Test void holdOnlyUnverifiedAmountAndShareItAcrossDetectionTasks() {
        var a = new ItemKey("test:a",0,"a",Set.of("oreIron"));
        var b = new ItemKey("test:b",0,"b",Set.of("oreIron"));
        var stock = new LinkedHashMap<ItemKey,Integer>();
        stock.put(a,7);
        stock.put(b,33);
        var req = new LiveQuestBook.Requirement(0,"detect","raw",a,32,10,40,false,false,false,LiveQuestBook.Kind.DETECT,"oreIron");
        assertEquals(Map.of(b,8),MaterialReserves.subtract(stock,Map.of(a,4),List.of(req,req)));
        assertEquals(Map.of(a,3,b,33),MaterialReserves.subtract(stock,Map.of(a,4),List.of()));
        assertEquals(7,stock.get(a));
    }

    @Test void saveManualRulesPerWorldWithoutSavingAnyTaskProgress(@TempDir Path dir) {
        var r = new MaterialReserves();
        var f = dir.resolve("test.json").toFile();
        r.useWorld(f);
        r.watch(new UUID(0,1),2,true);
        assertTrue(r.lock(IRON,3));
        assertTrue(r.protectOres(false));
        r.useWorld(dir.resolve("b.json").toFile());
        assertTrue(r.fixed().isEmpty());
        assertTrue(r.protectsOres());
        r.useWorld(f);
        assertFalse(r.protectsOres());
        assertEquals(Map.of(IRON,3),r.fixed());
        assertFalse(r.watching(new UUID(0,1)));
    }

    @Test void combineRealInputsAcrossOrdersWithoutDoubleCountingSavedComponents() {
        var recipes = Map.of(PIPE,craft(IRON,1,PIPE,6),MOTOR,craft(PIPE,2,MOTOR,1),PUMP,craft(PIPE,4,PUMP,1));
        var orders = List.of(new WorkshopPlan.Order(MOTOR,1,Map.of()),new WorkshopPlan.Order(PUMP,1,Map.of()));
        var plan = WorkshopPlan.compute(orders,1,Map.of(IRON,1),List.of(),
                k -> recipes.containsKey(k) ? List.of(recipes.get(k)) : List.of(),null,new BlockPos3(0,1,2),() -> false);
        assertTrue(plan.ready());
        assertTrue(plan.spare().isEmpty());
        assertEquals(Map.of(IRON,1),plan.supplied());
        assertEquals(2,plan.plans().size());
        assertThrows(java.util.concurrent.CancellationException.class,() -> WorkshopPlan.compute(orders,1,Map.of(),
                List.of(),k -> List.of(),null,null,() -> true));
    }

    private static LiveQuestBook.Requirement task(LiveQuestBook.Kind kind, int amount, int progress) {
        return new LiveQuestBook.Requirement(0,"","",IRON,amount,progress,3,false,false,false,kind,"");
    }

    @Test void reuseDetectionStockButRespectSubmissionsAndCraftProgress() {
        var req = List.of(task(LiveQuestBook.Kind.DETECT,8,2),task(LiveQuestBook.Kind.DETECT,6,0),
                task(LiveQuestBook.Kind.CRAFT,4,2),task(LiveQuestBook.Kind.SUBMIT,10,2),task(LiveQuestBook.Kind.SUBMIT,6,0));
        assertEquals(Map.of(IRON,9),WorkshopPlan.requests(req,Map.of(IRON,2)));
        assertEquals(Map.of(IRON,2),WorkshopPlan.requests(List.of(req.get(2)),Map.of()));
        assertEquals(Map.of(IRON,5),WorkshopPlan.requests(req.subList(0,2),Map.of()));
    }

    @Test void sizeLongRunsAcrossMinutesWithoutAllocatingTheSameFurnaceTwice() {
        var r = smelt(COKE,4800,10000);
        var furnace = new WorldStation(new BlockPos3(1,2,3),StationType.GT_SINGLEBLOCK,r.machineId,"BBF",0,140,-1);
        var used = Map.of(IRON,8,COKE,16);
        var step = new ProductionPlan.PlannedStage(0,r,furnace,8,8,used,List.of());
        var plan = ProductionPlan.ok(STEEL,8,List.of(step),used,used,null);
        var fast = LineSizing.estimate(List.of(plan),List.of(furnace,furnace),1).get(0);
        assertEquals(32,fast.required());
        assertEquals(31,fast.add());
        assertEquals(4,fast.buffer());
        assertEquals(0.25,fast.perMinute(),1e-8);
        var slow = LineSizing.estimate(List.of(plan),List.of(furnace),32).get(0);
        assertEquals(1,slow.required());
        assertEquals(0,slow.add());
        assertEquals(1.0,slow.utilization(),1e-8);
    }

    @Test void shareElectricCapacityAndCombineIdenticalRecipes() {
        var a = smelt(COKE,240,10000).withBaseEUt(24);
        var b = smelt(COAL,320,10000).withBaseEUt(28);
        var furnace = new WorldStation(new BlockPos3(1,2,3),StationType.GT_SINGLEBLOCK,a.machineId,"BBF",1,140,-1);
        var ia = new ProductionPlan.PlannedStage(0,a,furnace,1,1,Map.of(),List.of());
        var ib = new ProductionPlan.PlannedStage(1,b,furnace,1,1,Map.of(),List.of());
        var plan = ProductionPlan.ok(STEEL,2,List.of(ia,ib),Map.of(),Map.of(),null);
        var rows = LineSizing.estimate(List.of(plan,plan),List.of(furnace),1);
        assertEquals(2,rows.size());
        assertEquals(0,rows.stream().mapToInt(LineSizing.Load::add).sum());
        assertEquals(28,rows.stream().mapToLong(LineSizing.Load::power).sum());
        assertEquals(2,rows.get(0).batches());
    }

    private static RecipeStep smelt(ItemKey fuel, int ticks, int chance) {
        return new RecipeStep("bbf_"+fuel.registryId,RecipeStep.Kind.GT_MACHINE,"gt.recipe.primitiveblastfurnace",
                0,-1,0,false,false,chance,ticks,List.of(IngredientSpec.consumed(IRON,1),IngredientSpec.consumed(fuel,2)),
                List.of(),false,STEEL,1,List.of());
    }

    @Test void preferNineAvailableCokeUnlessCheckedOrUncertain() {
        var slow = smelt(COAL,7200,10000);
        var fast = smelt(COKE,4800,10000);
        var furnace = new WorldStation(new BlockPos3(1,2,3),StationType.GT_SINGLEBLOCK,slow.machineId,"BBF",0,140,-1);
        var used = Map.of(IRON,8,COAL,16);
        var stock = Map.of(IRON,8,COAL,16,COKE,7);
        var step = new ProductionPlan.PlannedStage(0,slow,furnace,8,8,used,List.of());
        var plan = ProductionPlan.ok(STEEL,8,List.of(step),used,stock,null);
        assertEquals(List.of(new OutputOpportunity(COKE,9,38400)),OutputOpportunity.find(plan,k -> List.of(slow,fast),Set.of()));
        assertTrue(OutputOpportunity.find(plan,k -> List.of(fast),Set.of(COKE)).isEmpty());
        assertTrue(OutputOpportunity.find(plan,k -> List.of(smelt(COKE,1,5000)),Set.of()).isEmpty());
    }
}
