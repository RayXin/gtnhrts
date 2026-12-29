package com.gtnhrts.production.recipe;

import com.gtnhrts.GtnhRtsMod;
import com.gtnhrts.ai.LiveQuestBook;
import com.gtnhrts.client.lifecycle.ClientWarmupManager;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.WorldStation;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/** 共享备料单按生产队列的次序展开。上一单的交付量始终留给上一单。 */
public record WorkshopPlan(List<ProductionPlan> plans, Map<ItemKey,Integer> supplied, Map<ItemKey,Integer> spare,
                           List<LineSizing.Load> capacity, long ticks, int minutes) {
    public record Order(ItemKey key, int count, Map<String,String> pins, ItemKey raw) {
        public Order(ItemKey key,int count,Map<String,String> pins) {
            this(key,count,pins,null);
        }

        public Order {
            if (key == null || count < 1 || count > ProductionQueue.QueueEntry.maxAllowedCount(key))
                throw new IllegalArgumentException("Invalid order quantity");
            pins = Map.copyOf(pins);
        }
        public static Order of(ItemKey key, int count) {
            return new Order(key,count,ProductionQueue.get().getEffectivePinnedRecipes(key,count));
        }

        /** 本订单选方只影响当前产物，沿用玩家指定的中间件和禁用配方。 */
        public Order withRoute(String route,IRecipeSource source) {
            for (var r:source.enabledProductionRecipes(key)) {
                if (!r.successfulRouteSignature().equals(route)) continue;
                String selected=PinnedRecipeSpec.encodeIndexedChoice(r);
                String fixed=ProductionQueue.lookupPinnedValue(pins,key);
                if (fixed!=null) {
                    if (!PinnedRecipeSpec.matchesExactRecipe(r,fixed))
                        throw new IllegalArgumentException("配方与已指定的做法冲突");
                    if (!PinnedRecipeSpec.recipeIdentityOf(fixed).isEmpty()) return this;
                }
                var choices=new LinkedHashMap<>(pins);
                choices.put(key.canonicalKey(),selected);
                return new Order(key,count,choices,raw);
            }
            throw new IllegalArgumentException("配方已变化或不可用，请重新查询 live_recipes");
        }

        public boolean usesRequestedMaterial(ProductionPlan plan) {
            return raw==null || plan.stages.stream().anyMatch(s->s.consumedInputs.getOrDefault(raw,0)>0);
        }

        public boolean directCast(ProductionPlan plan) {
            if (raw==null || !plan.success || plan.stages.size()!=2) return false;
            var melt=plan.stages.get(0);
            var cast=plan.stages.get(1);
            return melt.recipe.kind==RecipeStep.Kind.TIC_SMELTERY_MELT && melt.consumedInputs.size()==1
                    && melt.consumedInputs.getOrDefault(raw,0)>0 && melt.recipe.inputs.size()==1
                    && (cast.recipe.kind==RecipeStep.Kind.TIC_CASTING_TABLE || cast.recipe.kind==RecipeStep.Kind.TIC_CASTING_BASIN)
                    && cast.consumedInputs.size()==1 && cast.consumedInputs.getOrDefault(melt.recipe.primaryOutput,0)>0
                    && cast.recipe.primaryOutput.equals(key);
        }

        public String meltPin(RecipeStep melt) {
            return PinnedRecipeSpec.encodeWithFocusedInputs(melt,
                    List.of(PinnedRecipeSpec.SlotInput.single(raw,melt.inputs.get(0).count)));
        }
    }

    private static final AtomicLong SERIAL = new AtomicLong();

    public boolean ready() {
        return !plans.isEmpty() && plans.stream().allMatch(p -> p.success && !p.stages.isEmpty());
    }

    public long peakPower() {
        return capacity.stream().mapToLong(LineSizing.Load::power).sum();
    }

    public long steam() {
        return capacity.stream().mapToLong(LineSizing.Load::steam).sum();
    }

    private static final class Demand {
        int detected, submitted, crafted, available;
        void accept(LiveQuestBook.Requirement r) {
            switch (r.kind()) {
                case DETECT -> detected = Math.max(detected,r.desired());
                case SUBMIT -> submitted = Math.addExact(submitted,r.desired());
                case CRAFT -> crafted = Math.addExact(crafted,r.desired());
                default -> {}
            }
            available = Math.max(available,r.stock());
        }
    }

    /** 同一件东西能反复用于检测，交付会扣掉，制作次数只认任务书的记录。 */
    public static Map<ItemKey,Integer> requests(List<LiveQuestBook.Requirement> tasks, Map<ItemKey,Integer> running) {
        var needs = new LinkedHashMap<ItemKey,Demand>();
        for (var r : tasks) {
            if (!r.optional() && r.key() != null && r.desired() > 0)
                needs.computeIfAbsent(r.key(),key -> new Demand()).accept(r);
        }
        var result = new LinkedHashMap<ItemKey,Integer>();
        needs.forEach((k,v) -> {
            int required = Math.max(v.crafted,Math.max(v.submitted,v.detected)-v.available);
            int add = required - running.getOrDefault(k,0);
            if (add > 0) result.put(k,add);
        });
        return result;
    }

    public static CompletableFuture<WorkshopPlan> submit(List<Order> requested, int minutes) {
        var mc = Minecraft.getMinecraft();
        var orders = List.copyOf(requested);
        var registry = StationRegistry.get();
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var stations = List.copyOf(registry.getPlanningStations(mc.theWorld,feet));
        var available = registry.planningStock(mc);
        var cell = ItemKeyAdapter.getUniversalFluidCellKey();
        var source = InGameRecipeSource.get();
        var result = new CompletableFuture<WorkshopPlan>();
        boolean accepted = ClientWarmupManager.runWorldAsync("workshop:" + SERIAL.incrementAndGet(),() -> {
            try {
                if (!result.isCancelled())
                    result.complete(compute(orders,minutes,available,stations,source,cell,feet,result::isCancelled));
            } catch (RuntimeException failure) {
                if (!result.isCancelled()) {
                    GtnhRtsMod.LOG.warn("Workshop planning failed",failure);
                    result.completeExceptionally(failure);
                }
            }
        });
        if (!accepted) result.completeExceptionally(new IllegalStateException("Planner unavailable"));
        return result;
    }

    static WorkshopPlan compute(List<Order> orders, int minutes, Map<ItemKey,Integer> stock, List<WorldStation> stations,
                                IRecipeSource recipes, ItemKey cell, BlockPos3 feet, BooleanSupplier cancelled) {
        if (minutes <= 0 || minutes > 1440) throw new IllegalArgumentException("Invalid duration");
        var working = new LinkedHashMap<>(stock);
        var supplied = new LinkedHashMap<ItemKey,Integer>();
        var extra = new LinkedHashMap<ItemKey,Integer>();
        var plans = new ArrayList<ProductionPlan>();
        long ticks = 0;
        for (var order : orders) {
            if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException();
            var plan = planOrder(order,working,stations,recipes,cell,feet,cancelled);
            plans.add(plan);
            if (!plan.success) continue;
            ticks = ProductionTimeline.add(ticks,plan.timeline().remainingTicks());
            for (var e : plan.baseResourcesUsed.entrySet()) {
                int reused = Math.min(e.getValue(),extra.getOrDefault(e.getKey(),0));
                extra.computeIfPresent(e.getKey(),(k,v) -> v > reused ? v-reused : null);
                if (e.getValue() > reused) supplied.merge(e.getKey(),e.getValue()-reused,Math::addExact);
            }
            ProductionQueue.surplus(plan).forEach((k,n) -> extra.merge(k,n,Math::addExact));
            ProductionQueue.reservePlan(working,plan);
        }
        return new WorkshopPlan(List.copyOf(plans),Collections.unmodifiableMap(supplied),Collections.unmodifiableMap(extra),
                LineSizing.estimate(plans,stations,minutes),ticks,minutes);
    }

    /** 只在指定矿种的订单中优先试算直接熔炼和浇铸，保留玩家的选材、禁用配方和手动配方树。 */
    private static ProductionPlan planOrder(Order order,Map<ItemKey,Integer> stock,List<WorldStation> stations,
                                            IRecipeSource source,ItemKey cell,BlockPos3 feet,BooleanSupplier cancelled) {
        if (order.raw!=null && stock.getOrDefault(order.raw,0)>0 && !order.pins.containsKey(ProductionQueue.MANUAL_TREE_KEY)
                && ProductionQueue.lookupPinnedValue(order.pins,order.key)==null
                && stations.stream().anyMatch(s->s.type==com.gtnhrts.world.StationType.TIC_SMELTERY)) {
            for (var cast:source.enabledProductionRecipes(order.key)) {
                if (cast.kind!=RecipeStep.Kind.TIC_CASTING_TABLE && cast.kind!=RecipeStep.Kind.TIC_CASTING_BASIN) continue;
                for (var input:cast.inputs) for (var fluid:input.alternatives) {
                    if (!fluid.isSmelteryFluid() || ProductionQueue.lookupPinnedValue(order.pins,fluid)!=null) continue;
                    for (var melt:source.enabledProductionRecipes(fluid)) {
                        if (melt.kind!=RecipeStep.Kind.TIC_SMELTERY_MELT || melt.inputs.size()!=1
                                || !melt.inputs.get(0).accepts(order.raw)) continue;
                        String pin=order.meltPin(melt);
                        if (pin==null) continue;
                        var chosen=new LinkedHashMap<>(order.pins);
                        chosen.put(order.key.canonicalKey(),PinnedRecipeSpec.encodeIndexedChoice(cast));
                        chosen.put(fluid.canonicalKey(),pin);
                        var attempt=ProductionPlanner.planWithPreview(order.key,order.count,true,stock,stations,source,
                                chosen,cell,feet,null,cancelled);
                        if (order.directCast(attempt)) return attempt;
                    }
                }
            }
        }
        return ProductionPlanner.planWithPreview(order.key,order.count,true,stock,stations,source,
                order.pins,cell,feet,null,cancelled);
    }
}
