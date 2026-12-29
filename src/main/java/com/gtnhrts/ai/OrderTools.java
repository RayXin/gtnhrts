package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.gtnhrts.client.lifecycle.ClientWarmupManager;
import com.gtnhrts.production.execution.*;
import com.gtnhrts.production.recipe.*;
import com.gtnhrts.world.StationRegistry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static com.gtnhrts.ai.AiToolExecutor.*;
import static com.gtnhrts.ai.WorkshopTools.*;

final class OrderTools {
    private OrderTools() {}

    private record Draft(int world,String id,List<WorkshopPlan.Order> orders,CompletableFuture<WorkshopPlan> future) {}
    private static Draft draft;
    private static TrialBatch.Result receipt;
    private static String receiptId;

    static ItemKey deliveryProduct(String name,JsonObject args) {
        if (name.equals("finish_trial")) {
            var trial=TrialBatch.receipt();
            return trial==null?null:trial.product();
        }
        if (draft==null || draft.world!=ClientWarmupManager.currentSessionGeneration()
                || !draft.id.equals(getString(args,"plan","")) || !draft.future.isDone()
                || draft.future.isCompletedExceptionally()) return null;
        var plans=draft.future.join().plans();
        int order=getInt(args,"order",0)-1;
        if (order<0 || order>=plans.size()) return null;
        var stages=plans.get(order).stages;
        int index=getInt(args,"stage",0)-1;
        return index<0 || index>=stages.size()?null:stages.get(index).recipe.primaryOutput;
    }

    static String receiptToken(TrialBatch.Result trial) {
        if (trial==null || !trial.verified() || trial.remaining()<=0) return null;
        if (receipt!=trial) {
            receipt=trial;
            receiptId=UUID.randomUUID().toString();
        }
        return receiptId;
    }

    private static String recipes(JsonObject a) {
        var product=key(a);
        var source=InGameRecipeSource.get();
        if (!source.isIndexed()) {
            source.triggerAsyncWarmup();
            return ok("pending",true,"next","配方索引就绪后重查 live_recipes");
        }
        String machine=getString(a,"machine","").toLowerCase(Locale.ROOT);
        String input=getString(a,"input","").toLowerCase(Locale.ROOT);
        boolean detail=getBool(a,"detail",false);
        var options=source.enabledProductionRecipes(product).stream()
                .filter(r -> machine.isEmpty() || (r.machineId+" "+r.kind).toLowerCase(Locale.ROOT).contains(machine))
                .filter(r -> input.isEmpty() || r.inputs.stream().anyMatch(i -> i.alternatives.stream()
                        .anyMatch(k -> (k.canonicalKey()+" "+k.displayName).toLowerCase(Locale.ROOT).contains(input))))
                .toList();
        int offset=getInt(a,"offset",0),limit=getInt(a,"limit",16);
        var rows=new ArrayList<JsonObject>();
        var stock=detail?StationRegistry.get().planningStock(net.minecraft.client.Minecraft.getMinecraft()):null;
        for (var recipe:options.stream().skip(offset).limit(limit).toList()) {
            var ins=new ArrayList<JsonObject>();
            var uses=new java.util.HashMap<ItemKey,JsonObject>();
            for (var ingredient:recipe.inputs) {
                if (ingredient.isProgrammedCircuit) continue;
                var part=row("item",ingredient.displayAlternative(),"count",ingredient.count);
                if (stock!=null) {
                    long usable=0;
                    for (var entry:stock.entrySet()) {
                        if (entry.getValue()<=0 || !ingredient.accepts(entry.getKey())) continue;
                        usable+=entry.getValue();
                        var previous=uses.putIfAbsent(entry.getKey(),part);
                        if (previous!=null) {
                            previous.addProperty("shared",true);
                            part.addProperty("shared",true);
                        }
                    }
                    part.addProperty("usable",usable);
                }
                if (ingredient.nonConsumed) part.addProperty("retained",true);
                if (ingredient.consumptionChance!=10000) part.addProperty("chance",ingredient.consumptionChance);
                if (ingredient.alternatives.size()>1) {
                    part.addProperty("choices",ingredient.alternatives.size());
                    if (detail) part.add("examples",row("v",ingredient.alternatives.stream().limit(8).toList()).get("v"));
                }
                ins.add(part);
            }
            var entry=row("route",recipe.successfulRouteSignature(),"kind",recipe.kind,"machine",recipe.machineId,
                    "count",recipe.primaryOutputCount,"inputs",ins,"ticks",recipe.durationTicks,"euT",recipe.baseEUt(),"tier",recipe.minTier);
            if (recipe.requiredCircuit>=0) entry.addProperty("circuit",recipe.requiredCircuit);
            if (recipe.requiresCleanroom) entry.addProperty("cleanroom",true);
            if (recipe.requiredHeat>0) entry.addProperty("heat",recipe.requiredHeat);
            if (recipe.outputChance!=10000) entry.addProperty("chance",recipe.outputChance);
            if (detail) entry.add("extra",row("v",recipe.extraOutputs).get("v"));
            rows.add(entry);
        }
        return ok("product",product,"total",options.size(),"rows",rows,"nextOffset",offset+limit<options.size()?offset+limit:null);
    }

    static String execute(String name,JsonObject a) {
        if (name.equals("live_recipes")) return recipes(a);
        if (name.equals("trial_receipt") || name.equals("finish_trial")) {
            var verified = TrialBatch.receipt();
            if (name.equals("finish_trial")) {
                if (receipt==null || receipt!=verified || !a.get("receipt").getAsString().equals(receiptId))
                    return errJson("请重新读取试产回执");
                return started(TrialBatch.finish(verified));
            }
            return ok("result",verified,"receipt",receiptToken(verified));
        }
        int world = ClientWarmupManager.currentSessionGeneration();
        if (name.equals("workshop_plan")) {
            if (draft!=null && draft.world==world && !draft.future.isDone())
                return errJson("请等现有备料计划算完再重新规划");
            var goals = new LinkedHashMap<ItemKey,Integer>();
            var ores = new LinkedHashMap<ItemKey,ItemKey>();
            var routes = new LinkedHashMap<ItemKey,String>();
            for (var request : array(a,"orders")) {
                var product=key(request);
                if (goals.containsKey(product) && (ores.containsKey(product) || request.has("raw")))
                    return errJson("同一种矿产物请合并后规划");
                String route=getString(request,"route","");
                if (goals.containsKey(product) && !route.equals(routes.getOrDefault(product,"")))
                    return errJson("同一种产物选择了不同做法，请分开下单");
                if (!route.isEmpty()) routes.put(product,route);
                if (request.has("raw")) ores.put(product,key(request.getAsJsonObject("raw")));
                goals.merge(product,request.get("count").getAsInt(),Math::addExact);
            }
            var orders = new ArrayList<WorkshopPlan.Order>();
            for (var e : goals.entrySet()) {
                int max = ProductionQueue.QueueEntry.maxAllowedCount(e.getKey());
                if (e.getValue()>max) return errJson(e.getKey().displayName+" 单次至多 "+max);
                var o=WorkshopPlan.Order.of(e.getKey(),e.getValue());
                if (routes.containsKey(o.key())) o=o.withRoute(routes.get(o.key()),InGameRecipeSource.get());
                orders.add(ores.containsKey(o.key()) ? new WorkshopPlan.Order(o.key(),o.count(),o.pins(),ores.get(o.key())) : o);
            }
            StationRegistry.get().scanAroundPlayer();
            draft = new Draft(world,UUID.randomUUID().toString(),orders,WorkshopPlan.submit(orders,getInt(a,"minutes",1)));
            return ok("plan",draft.id,"pending",true);
        }
        if (draft==null || world!=draft.world || !draft.id.equals(a.get("plan").getAsString()))
            return errJson("备料计划已使用或已变更，请按当前库存重算");
        if (!draft.future.isDone()) return ok("plan",draft.id,"pending",true);
        if (draft.future.isCompletedExceptionally()) return errJson("未算出备料计划，请检查配方索引和当前世界");
        var plan = draft.future.join();
        if (name.equals("workshop_result")) return report(plan);
        if (name.equals("produce_orders")) return queue(plan);
        int order = a.get("order").getAsInt()-1;
        if (order>=plan.plans().size()) return errJson("没有这张订单");
        var p = plan.plans().get(order);
        var request=draft.orders.get(order);
        if (!request.usesRequestedMaterial(p)) return errJson("当前配方未使用指定矿料，请核对用料");
        if (name.equals("cast_ore")) return cast(request,p);
        int index = a.get("stage").getAsInt()-1;
        if (!p.success || index>=p.stages.size()) return errJson("该工序尚不可用，请先核对缺料");
        var stage = p.stages.get(index);
        if (name.equals("rush_order") && TaskManager.get().waitingOrder()==null)
            return ok("started",false,"canInsert",false,"notice","主线当前没有空档。等待投料、检查或收料结束。");
        var result = name.equals("rush_order") ? ParallelOrder.start(stage)
                : TrialBatch.start(stage,stage.recipe.primaryOutput.matches(p.target)?p.targetCount:stage.expectedOutputCount);
        if (result.ok) draft=null;
        return started(result);
    }

    private static String report(WorkshopPlan plan) {
        var orders = new ArrayList<JsonObject>();
        for (var p : plan.plans()) {
            var steps = new ArrayList<JsonObject>();
            for (var s : p.stages) steps.add(row("stage",steps.size()+1,"recipe",s.recipe.recipeId,"route",s.recipe.successfulRouteSignature(),
                    "machine",s.recipe.machineId,"pos",s.station==null?null:s.station.pos,"circuit",s.recipe.requiredCircuit,
                    "kind",s.recipe.kind,"hot",HotItemSafetyHelper.stageProducesHotItem(s),
                    "requiresProtection",!HotItemSafetyHelper.canCarryProduct(net.minecraft.client.Minecraft.getMinecraft().thePlayer,s.recipe.primaryOutput),
                    "euT",s.recipe.baseEUt(),"tier",s.recipe.minTier,"steamMulti",s.station!=null && s.station.isSteamMultiblock(),
                    "batches",s.batches,"ticks",s.estimatedDurationTicks(),"target",s.recipe.primaryOutput,
                    "output",s.expectedOutputCount,"inputs",items(s.consumedInputs),"tools",s.requiredTools,
                    "trial",TrialBatch.eligible(s),"rush",ParallelOrder.eligible(s)));
            var order=draft.orders.get(orders.size());
            var info=row("order",orders.size()+1,"item",p.target,"count",p.targetCount,"ready",p.success,
                    "summary",p.summary,"missing",p.missing,"steps",steps);
            if (order.raw()!=null) {
                info.add("raw",row("registryId",order.raw().registryId,"meta",order.raw().meta));
                info.addProperty("directCast",order.directCast(p));
            }
            orders.add(info);
        }
        var loads = plan.capacity().stream().map(l -> row("machine",l.recipe().machineId,
                "tier",l.recipe().minTier,"model",l.model()==null?null:l.model().metaTileId,
                "circuit",l.recipe().requiredCircuit,"product",l.recipe().primaryOutput,"batches",l.batches(),
                "perMinute",l.perMinute(),"required",l.required(),"add",l.add(),"reuse",l.matched(),
                "buffer",l.buffer(),"euPerTick",l.power(),"steam",l.steam(),"utilization",Double.isFinite(l.utilization())?l.utilization():null,
                "estimateOnly",l.provisional())).toList();
        return ok("plan",draft.id,"pending",false,"ready",plan.ready(),"orders",orders,"supplies",items(plan.supplied()),
                "spare",items(plan.spare()),"capacity",loads,"peakEuPerTick",plan.peakPower(),"steam",plan.steam(),
                "ticks",plan.ticks(),"minutes",plan.minutes(),"canInsert",TaskManager.get().waitingOrder()!=null);
    }

    private static String cast(WorkshopPlan.Order order,ProductionPlan plan) {
        if (!order.directCast(plan)) return errJson("请先核对指定矿料、熔炼配方和铸模");
        var tasks=TaskManager.get();
        var queue=ProductionQueue.get();
        if (tasks.terminalBusy() || tasks.hasRecoverableJob() || !queue.isEmpty())
            return errJson("请先收尾现有任务并检查生产队列");
        var melt=plan.stages.get(0);
        var cast=plan.stages.get(1);
        var pin=order.meltPin(melt.recipe);
        var stock=StationRegistry.get().planningStock(net.minecraft.client.Minecraft.getMinecraft());
        if (pin==null || stock.getOrDefault(order.raw(),0)<melt.consumedInputs.get(order.raw())
                || !order.pins().equals(queue.getEffectivePinnedRecipes(order.key(),order.count())))
            return errJson("原料、预留或指定配方已变，请重新规划");
        int index=queue.addNewEntryWithPinnedRecipe(order.key(),ItemKeyAdapter.toStack(order.key()),order.count(),
                PinnedRecipeSpec.encodeMenuChoice(cast.recipe,cast));
        if (index<0) return errJson("无法加入生产队列");
        queue.getEntries().get(index).setRoutePin(melt.recipe.primaryOutput,pin);
        if (!tasks.startQueueEntry(index)) {
            queue.remove(index);
            return errJson(tasks.getLastNotice());
        }
        draft=null;
        return ok("started",true,"count",order.count());
    }

    private static String queue(WorkshopPlan plan) {
        if (draft.orders.stream().anyMatch(o->o.raw()!=null)) return errJson("请分矿种使用 cast_ore 或 trial_batch");
        var tasks = TaskManager.get();
        var queue = ProductionQueue.get();
        if (!plan.ready()) return errJson("请先核对计划中的缺料和设备");
        if (tasks.terminalBusy() || tasks.hasRecoverableJob() || !queue.isEmpty())
            return errJson("请先收尾现有任务并检查生产队列");
        for (var o : draft.orders) {
            int index = queue.addNewEntryWithPinnedRecipe(o.key(),ItemKeyAdapter.toStack(o.key()),o.count(),
                    ProductionQueue.lookupPinnedValue(o.pins(),o.key()));
            if (index<0) {
                while (!queue.isEmpty()) queue.remove(0);
                return errJson("队列无法容纳这批订单");
            }
        }
        draft=null;
        if (!tasks.startQueueProduction()) {
            while (!queue.isEmpty()) queue.remove(0);
            return errJson(tasks.getLastNotice());
        }
        queue.flushQueue();
        return ok("started",true,"orders",plan.plans().size());
    }
}
