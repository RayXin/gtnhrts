package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.gtnhrts.compat.SpiceHistory;
import com.gtnhrts.compat.Kitchen;
import com.gtnhrts.production.execution.actions.OvenCookAction;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.compat.SpiceHistory.Score;
import com.gtnhrts.features.survival.AutoEat;
import com.gtnhrts.features.survival.CultivationAction;
import com.gtnhrts.features.survival.WorkArea;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.recipe.*;
import com.gtnhrts.world.StationRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;

import java.util.*;
import java.util.concurrent.CompletableFuture;

import static com.gtnhrts.ai.AiToolExecutor.*;
import static com.gtnhrts.ai.WorkshopTools.*;

/** 先吃随身食物，再取现货，最后按本局配方备一份。每次食用只发一次使用请求。 */
final class TasteGoal implements GoalRunner.Goal {
    private final int limit;
    private final boolean cook;
    private final int fuelSlot;
    private final String query;
    private final Set<ItemKey> skipped=new HashSet<>();
    private WorkArea field;
    private Score before;
    private ItemStack serving;
    private ItemKey selected;
    private int heldBefore, attempts, eaten, points;
    private boolean ordered;
    private CompletableFuture<ProductionPlan> planning;
    private List<ItemKey> recipes;
    private int index;

    TasteGoal(int count,boolean cook,String query,WorkArea field,int fuelSlot) {
        this.fuelSlot=fuelSlot;
        this.limit=count;
        this.cook=cook;
        this.query=query.toLowerCase(Locale.ROOT);
        this.field=field;
    }

    private static boolean foodId(ItemKey k) {
        return (k.registryId.startsWith("harvestcraft:") || k.registryId.startsWith("minecraft:"))
                && !k.registryId.contains("#");
    }

    private static boolean candidate(SpiceHistory history,ItemKey key,String query) {
        if (!foodId(key) || !query.isBlank() && !(key.registryId+" "+key.displayName).toLowerCase(Locale.ROOT).contains(query))
            return false;
        var stack=ItemKeyAdapter.toStack(key);
        return AutoEat.edible(stack) && history.eligible(stack);
    }

    private static List<ItemKey> menu(SpiceHistory history, Map<ItemKey,Integer> available, Map<ItemKey,Integer> bag,String query) {
        return available.keySet().stream().filter(k->candidate(history,k,query))
                .sorted(Comparator.comparing((ItemKey k)->!bag.containsKey(k)).thenComparing(ItemKey::canonicalKey)).toList();
    }

    static String status(Minecraft mc,JsonObject a) {
        var history=new SpiceHistory(mc.thePlayer);
        var now=history.score();
        var registry=StationRegistry.get();
        var bag=registry.collectPlayerInventoryStock(mc.thePlayer);
        var stock=MaterialReserves.get().available(mc,registry.collectAvailableStock(mc.thePlayer));
        var rows=menu(history,stock,bag,getString(a,"query","").toLowerCase(Locale.ROOT)).stream()
                .map(k->row("item",k,"available",stock.get(k),"held",bag.getOrDefault(k,0))).toList();
        return page(a,rows,row("foods",now.foods(),"points",now.points(),"canEat",mc.thePlayer.canEat(false)));
    }

    static boolean verified(Score before,Score now,boolean known,int oldCount,int held) {
        return known && now.foods()==before.foods()+1 && now.points()>before.points() && oldCount-held==1;
    }

    static boolean stocked(List<IngredientSpec> ingredients,Map<ItemKey,Integer> stock) {
        var used=new HashMap<ItemKey,Integer>();
        for (var spec:IngredientSpec.allocationOrder(ingredients)) {
            if (spec.isProgrammedCircuit) continue;
            int need=spec.count;
            for (var e:stock.entrySet()) {
                if (!spec.accepts(e.getKey()) || spec.nonConsumed && e.getKey().remainingCraftUses==0) continue;
                int take=Math.min(need,e.getValue()-used.getOrDefault(e.getKey(),0));
                used.merge(e.getKey(),take,Integer::sum);
                need-=take;
                if (need==0) break;
            }
            if (need>0) return false;
        }
        return true;
    }

    private boolean bake(Minecraft mc,SpiceHistory history,Map<ItemKey,Integer> stock,Map<ItemKey,Integer> available) {
        if (fuelSlot<0 || mc.thePlayer.inventory.mainInventory[fuelSlot]==null) return false;
        for (var oven:Kitchen.nearby(mc,InputOverrideHandler.getPlayerFeet(mc.thePlayer),16)) {
            if (!Kitchen.kind(oven.getClass().getName()).equals("oven")) continue;
            for (int i=0;i<36;i++) {
                var raw=mc.thePlayer.inventory.mainInventory[i];
                if (i==fuelSlot || raw==null || TaskManager.isReservedProductionHotbarSlot(i)
                        || !available.containsKey(ItemKeyAdapter.fromStack(raw))) continue;
                var cooked=Kitchen.result(oven,raw);
                if (cooked==null) continue;
                var food=ItemKeyAdapter.fromStack(cooked);
                if (skipped.contains(food) || stock.containsKey(food) || !candidate(history,food,query)) continue;
                if (!TaskManager.get().startOperation("烹饪",new OvenCookAction(mc,oven,i,fuelSlot))) return false;
                selected=food;
                ordered=true;
                return true;
            }
        }
        return false;
    }

    private void next() {
        skipped.add(selected);
        selected=null;
        serving=null;
        planning=null;
        ordered=false;
        attempts=0;
    }

    private void end(GoalRunner runner,String reason) {
        Harness.tasting(runner,eaten,points);
        runner.finish(reason);
    }

    @Override public void advance(Minecraft mc,GoalRunner runner) {
        var history=new SpiceHistory(mc.thePlayer);
        var tm=TaskManager.get();
        var registry=StationRegistry.get();
        var bag=registry.collectPlayerInventoryStock(mc.thePlayer);
        if (serving!=null) {
            var now=history.score();
            if (!verified(before,now,history.eaten(serving),heldBefore,bag.getOrDefault(selected,0))) {
                if (++attempts<=12) { tm.setNotice("等待尝鲜记录和背包同步"); return; }
                end(runner,"未确认这份食物的消耗与永久积分，已停止进食");
                return;
            }
            eaten++;
            points+=now.points()-before.points();
            Harness.tasting(runner,eaten,points);
            next();
            if (eaten>=limit) { runner.complete("尝鲜 "+eaten+" 种，增加 "+points+" 分"); return; }
        }
        if (field!=null) {
            var harvest=new CultivationAction(field,1,null,"","");
            if (!tm.startOperation("收获食材",harvest)) end(runner,"未能开始收获");
            else runner.expect(harvest);
            field=null;
            return;
        }
        if (!runner.previousSucceeded()) { end(runner,"收获未完成，请检查田地"); return; }
        if (!mc.thePlayer.canEat(false)) {
            Harness.tasting(runner,eaten,points);
            Harness.full(runner,limit-eaten);
            runner.finish("已吃饱，已交回控制权。饥饿后按永久记录继续选菜");
            return;
        }
        var stock=registry.collectAvailableStock(mc.thePlayer);
        var available=MaterialReserves.get().available(mc,stock);
        if (selected==null) {
            selected=menu(history,available,bag,query).stream().filter(k->!skipped.contains(k)).findFirst().orElse(null);
            if ((selected==null || !bag.containsKey(selected)) && runner.checkingStorage()) {
                selected=null;
                return;
            }
            if (selected==null && cook) {
                if (recipes==null && bake(mc,history,stock,available)) return;
                var source=InGameRecipeSource.get();
                if (!source.isSearchCatalogReady()) {
                    source.triggerAsyncWarmup();
                    if (++attempts>300) end(runner,"配方索引尚未就绪");
                    return;
                }
                if (recipes==null) recipes=source.getAllCraftableOutputKeys().stream().filter(TasteGoal::foodId)
                        .sorted(Comparator.comparing(ItemKey::canonicalKey)).toList();
                // 每个调度周期只检查一小批，避免在客户端线程一次枚举整本配方。
                for (int left=20;index<recipes.size() && left-->0;) {
                    var item=recipes.get(index++);
                    if (skipped.contains(item) || stock.containsKey(item) || !candidate(history,item,query)) continue;
                    if (source.findRecipesProducing(item).stream().anyMatch(r->!r.isRecycle && r.outputChance==10000
                            && !r.inputs.isEmpty() && stocked(r.inputs,available))) {
                        selected=item;
                        break;
                    }
                }
                if (selected==null && index<recipes.size()) { tm.setNotice("按库存检查食谱"); return; }
            }
            if (selected==null) { end(runner,"没有可用的新菜，请检查食材、厨具和库存"); return; }
        }
        int held=bag.getOrDefault(selected,0);
        if (held>0 && available.getOrDefault(selected,0)>0) {
            var sample=ItemKeyAdapter.toStack(selected);
            if (!history.eligible(sample)) { next(); return; }
            before=history.score();
            heldBefore=held;
            attempts=0;
            if (!AutoEat.get().serve(mc,sample)) { end(runner,"无法安全进食，请核对快捷栏和物品"); return; }
            serving=sample;
            return;
        }
        if (ordered) { end(runner,"没有收到预期的食物，已停止补做"); return; }
        if (!runner.makeRoom(mc,2)) return;
        if (available.getOrDefault(selected,0)>0) {
            ordered=tm.startFetchFromStorage(selected,1);
            if (!ordered) next();
            return;
        }
        if (stock.containsKey(selected)) { next(); return; }
        if (planning==null) {
            planning=tm.planGoal(mc,selected,1,stock);
            tm.setNotice("核对食谱 "+selected.displayName);
            return;
        }
        if (!planning.isDone()) return;
        var plan=planning.join();
        if (!plan.success || plan.stages.size()!=1 || !stocked(plan.stages.get(0).recipe.inputs,available)) { next(); return; }
        var stage=plan.stages.get(0);
        ordered=tm.enqueueOrStart(selected,ItemKeyAdapter.toStack(selected),1,PinnedRecipeSpec.encodeMenuChoice(stage.recipe,stage));
        if (!ordered) end(runner,tm.getLastNotice());
    }
}
