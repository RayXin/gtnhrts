package com.gtnhrts.ai;

import com.gtnhrts.GtnhRtsMod;
import com.gtnhrts.production.execution.ParallelOrder;
import com.gtnhrts.production.execution.ProductionJob;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.recipe.IRecipeSource;
import com.gtnhrts.production.recipe.InGameRecipeSource;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ProductionPlan;
import com.gtnhrts.production.recipe.WorkshopStock;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.WorldStation;
import net.minecraft.client.Minecraft;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 有多个已解锁前置时优先开长工序，等出料时只试做明确需要的检测件。 */
final class QuestWorkshop {
    private record Part(UUID id, ItemKey key, int quantity) {}
    private final Set<Part> attempted = new HashSet<>();
    private Part part;
    private ProductionJob owner;
    private CompletableFuture<ProductionPlan> planning;
    private int delay;

    static UUID first(Minecraft mc, QuestRoute route, Set<UUID> deferred) {
        var fallback = route.next(deferred);
        var source = InGameRecipeSource.get();
        if (!source.isIndexed() || route.steps().stream().filter(n -> n.ready() && n.automatic()).limit(2).count() < 2)
            return fallback;
        var book = new LiveQuestBook(mc);
        var registry = StationRegistry.get();
        var stock = registry.collectAvailableStock(mc.thePlayer);
        var stations = registry.getStations();
        long max = 20 * 30;
        UUID selected = fallback;
        for (var step : route.steps()) {
            if (!step.ready() || !step.automatic() || deferred.contains(step.id())) continue;
            var detail = book.detail(step.id(),stock);
            if (detail == null || detail.alternative()) continue;
            for (var r : LiveQuestBook.required(detail,-1)) {
                if (!useful(r)) continue;
                long ticks = shortest(r.key(),r.missing(),source,stations);
                if (ticks > max) {
                    max = ticks;
                    selected = step.id();
                }
            }
        }
        return selected;
    }

    static long shortest(ItemKey key, int quantity, IRecipeSource source, List<WorldStation> stations) {
        long shortest = Long.MAX_VALUE;
        for (var r : source.enabledProductionRecipes(key)) {
            if (r.isCraftingRecipe()) return 0;
            if (!r.isMachineRecipe() || r.primaryOutputCount <= 0) continue;
            int batches = (quantity-1)/r.primaryOutputCount+1;
            for (var s : stations) {
                if (s.supportsMachine(r.machineId,r.minTier,r.requiredHeat,r.requiresCleanroom) && s.supportsCircuit(r.requiredCircuit))
                    shortest = Math.min(shortest,WorldStation.estimateDurationTicksOn(s,r,batches));
            }
        }
        return shortest == Long.MAX_VALUE ? 0 : shortest;
    }

    static boolean useful(LiveQuestBook.Requirement r) {
        return !r.oneOf() && !r.optional() && r.kind() == LiveQuestBook.Kind.DETECT && !r.done()
                && r.key() != null && !r.key().isFluid() && r.missing() > 0 && r.missing() <= 64;
    }

    void clear() {
        if (planning != null) planning.cancel(false);
        planning = null;
        part = null;
        owner = null;
        delay = 0;
        attempted.clear();
    }

    void poll(Minecraft mc, UUID target, UUID current, Map<UUID,UUID> branches, Set<UUID> deferred) {
        var tasks = TaskManager.get();
        var job = tasks.waitingOrder();
        if (job == null || planning != null && !planning.isDone()) return;
        if (owner != job) {
            clear();
            owner = job;
        }
        if (planning == null && delay-- > 0) return;
        delay = 40;
        var book = new LiveQuestBook(mc);
        var path = book.route(List.of(target),branches);
        var stock = WorkshopStock.current(mc);
        var candidates = new java.util.LinkedHashSet<Part>();
        for (var node : path.steps()) {
            if (!node.ready() || !node.automatic() || node.id().equals(current) || deferred.contains(node.id())) continue;
            var detail = book.detail(node.id(),stock.available());
            if (detail == null || detail.alternative() || detail.quest().complete()) continue;
            var needs = LiveQuestBook.required(detail,-1);
            if (needs.stream().anyMatch(r -> !r.done() && r.kind() != LiveQuestBook.Kind.DETECT)) continue;
            for (var r : needs) {
                if (!useful(r) || r.matches(job.getPlan().target)) continue;
                var counts = stock.amounts(r::matches);
                if (counts.running() > 0 || counts.output() > 0) continue;
                candidates.add(new Part(node.id(),r.key(),r.missing()));
            }
        }
        if (planning != null) {
            var completed = planning;
            planning = null;
            if (!candidates.contains(part) || completed.isCompletedExceptionally()) return;
            var plan = completed.join();
            if (!plan.success || plan.stages.size() != 1) return;
            var result = ParallelOrder.start(plan.stages.get(0));
            GtnhRtsMod.LOG.info("Quest #{} parallel step {}: {}",LiveQuestBook.number(part.id),part.key,result);
            if (result.ok) TaskManager.sendChat(result.message+zhEn("，用于 #"," for #")+LiveQuestBook.number(part.id));
            return;
        }
        for (var candidate : candidates) {
            if (!attempted.add(candidate)) continue;
            part = candidate;
            planning = tasks.planGoal(mc,candidate.key,candidate.quantity,stock.available(),true);
            break;
        }
    }
}
