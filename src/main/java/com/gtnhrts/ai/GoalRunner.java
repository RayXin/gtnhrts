package com.gtnhrts.ai;

import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.FailureLog;
import com.gtnhrts.RtsConfig;
import com.gtnhrts.building.projection.BuildReview;
import com.gtnhrts.building.projection.GhostProjection;
import com.gtnhrts.features.survival.SupplyTrip;
import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.SurplusDeposit;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.production.execution.actions.StorageSearch;
import com.gtnhrts.production.execution.actions.MachineVisitAction;
import com.gtnhrts.production.recipe.InGameRecipeSource;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.ProductionPlan;
import com.gtnhrts.production.recipe.OutputOpportunity;
import com.gtnhrts.production.recipe.ProductionQueue;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;

import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 只在上一个动作交还控制权后读取游戏进度。没有模型回调或后台轮询线程。 */
public final class GoalRunner {
    public interface Goal {
        void advance(Minecraft mc, GoalRunner runner);
        default void shortage(GoalRunner runner, String reason) { runner.finish(reason); }
    }
    record Source(ItemKey item, ItemKey smelted, AgentPlan.Site home,
                  BiFunction<Minecraft, Need, IExecutionStep> collect) {
        boolean supplies(Need need, boolean smelting) {
            return smelting ? smelted != null && need.matches(smelted) : need.matches(item);
        }
    }
    // 仓库索引只记录种类和数量。电量和液体装量必须在开箱后核对实物。
    public record Supply(String label, Predicate<ItemStack> candidate, Predicate<ItemStack> verify, int amount) {
        int held(Minecraft mc) {
            int count = 0;
            for (var stack : ProductionInventory.slots(mc.thePlayer.inventory.mainInventory)) {
                if (stack != null && (verify == null ? candidate : verify).test(stack)) count += stack.stackSize;
            }
            return count;
        }
    }

    record Need(ItemKey key, String ore, int amount, boolean craft, boolean ignoreToolMaterial) {
        Need(ItemKey key, String ore, int amount, boolean craft) {
            this(key, ore, amount, craft, false);
        }

        public boolean matches(ItemKey item) {
            if (item == null) return false;
            if (item.matches(key) || ore != null && !ore.isEmpty() && item.hasOreTag(ore)) return true;
            int parts = key.registryId.indexOf("#tic=");
            return ignoreToolMaterial && parts > 0 && item.registryId.indexOf("#tic=") == parts
                    && item.registryId.regionMatches(0, key.registryId, 0, parts);
        }

        int count(Map<ItemKey, Integer> stock) {
            return stock.entrySet().stream().filter(e -> matches(e.getKey())).mapToInt(Map.Entry::getValue).sum();
        }
    }

    private static GoalRunner active;
    private final List<Goal> goals;
    private final List<Source> sources = new ArrayList<>();
    private Goal prepareBuild, excursion;
    private int step;
    private int dimension;
    private final int sourceDimension;
    private final TaskManager tasks = TaskManager.get();
    private int delay;
    private boolean indexed;
    private Need pending;
    private String pendingOrder;
    private Need planning;
    private CompletableFuture<ProductionPlan> estimate;
    private final Map<Supply, StorageSearch> searches = new java.util.HashMap<>();
    private final java.util.Set<ItemKey> checkedOutputs = new java.util.HashSet<>();
    private final java.util.Set<Need> staged = new java.util.HashSet<>();
    private final java.util.Set<BlockPos3> deposits = new java.util.HashSet<>();
    private int previous;
    private String consent;
    private Object expected;
    private boolean verified;

    boolean preparingBuild() { return prepareBuild!=null; }

    void expect(Object action) {
        expected = action;
        verified = false;
    }

    public static void trialStarted(IExecutionStep trial) {
        if (active!=null && active.expected==BuildReview.class) active.expect(trial);
    }

    public static void verified(Object action) {
        if (active!=null && active.expected!=null && active.expected==action) active.verified=true;
    }

    boolean previousSucceeded() { return expected==null || verified; }

    void completeVerified(String message) {
        if (verified) complete(message);
        else finish(zhEn("没有收到上一步完成回执，请检查现场","No completion receipt. Check the previous step."));
    }

    private final java.util.Set<String> approved = new java.util.HashSet<>();

    private GoalRunner(List<Goal> goals, int dimension) {
        this.goals = List.copyOf(goals);
        this.sourceDimension = dimension;
        this.dimension = dimension;
    }

    static GoalRunner current() { return active; }
    public static boolean active() { return active != null; }
    public static boolean tasting() { return active!=null && active.goals.get(active.step) instanceof TasteGoal; }
    public static boolean waiting() { return active != null && active.consent != null; }
    public static String pendingAction() { return waiting() ? active.consent : ""; }
    static int step() { return active == null ? 0 : active.step + 1; }
    static int total() { return active == null ? 0 : active.goals.size(); }

    static boolean begin(Minecraft mc, List<Goal> goals, String label) {
        return begin(mc, goals, label, List.of());
    }

    static boolean begin(Minecraft mc, List<Goal> goals, String label, List<Source> sources) {
        if (goals.isEmpty() || active != null || BuildReview.waiting() || BuildReview.building() || TaskManager.get().terminalBusy()
                || mc.thePlayer.isDead || mc.thePlayer.inventory.getItemStack() != null) return false;
        active = new GoalRunner(goals, mc.thePlayer.dimension);
        active.sources.addAll(sources);
        TaskManager.get().setNotice(label);
        return true;
    }

    public static void cancel() {
        if (active != null) active.clearEstimate();
        active = null;
    }

    /** 仓库和采集坐标只在各自的维度使用。 */
    public static void arrived(int dimension) {
        if (active == null) return;
        active.searches.clear();
        active.deposits.clear();
        active.dimension = dimension;
        active.checkedOutputs.clear();
        active.indexed = false;
    }

    private void clearEstimate() {
        if (estimate != null) estimate.cancel(false);
        estimate = null;
        planning = null;
    }

    public static String approve() {
        if (!waiting()) return zhEn("没有待确认的任务", "No task to approve");
        active.approved.add(active.consent);
        active.consent = null;
        return zhEn("已确认本次任务", "Current task approved");
    }

    public static void tick(Minecraft mc) {
        var run = active;
        if (run == null) return;
        if (mc.thePlayer.isDead || mc.thePlayer.dimension != run.dimension) {
            if (!run.tasks.travellingForSupplies()) run.finish(zhEn("角色或维度已改变，任务已停止", "Player or dimension changed. Stopped"));
            return;
        }
        if (waiting() && RtsConfig.fullAccess) approve();
        if (waiting() || BuildReview.waiting() || BuildReview.building()) return;
        try {
            Goal next = run.excursion != null ? run.excursion
                    : run.prepareBuild == null ? run.goals.get(run.step) : run.prepareBuild;
            if (run.tasks.terminalBusy()) {
                if (run.pendingOrder != null && next instanceof TechnologyGoal quest)
                    quest.pendingOrder(mc,run.pendingOrder);
                return;
            }
            run.pendingOrder = null;
            if (NavigationEngine.get().isBusy() || !HeadlessContainerHelper.canUsePlayerInventory(mc)
                    || run.delay-- > 0) return;
            run.delay = 8;
            next.advance(mc, run);
        } catch (RuntimeException | LinkageError error) {
            com.gtnhrts.GtnhRtsMod.LOG.warn("Could not advance the current goal", error);
            run.finish(zhEn("无法读取当前任务，请检查任务书和库存", "Check the quest book and inventory"));
        }
    }

    void complete(String message) {
        progressed();
        Harness.progress(this,++step);
        if (step == goals.size()) {
            finish(goals.size() == 1 ? message : zhEn("已完成全部步骤 ", "All steps completed ") + step + " · " + message);
        } else {
            tasks.setNotice(zhEn("准备执行下一步 ", "Starting next step ") + (step + 1) + "/" + goals.size());
            FailureLog.event(message);
        }
    }

    void finish(String message) {
        Harness.goal(this,step == goals.size(),message);
        tasks.setNotice(message);
        FailureLog.event(message);
        cancel();
    }

    void waitForServer(String text) {
        delay = 30;
        tasks.setNotice(text);
    }

    boolean consent(Minecraft mc, String action) {
        if (RtsConfig.fullAccess || approved.contains(action)) return true;
        consent = action;
        String prompt = action + zhEn("。输入 /rts confirm 继续，/rts cancel 停止",
                ". Use /rts confirm to continue or /rts cancel to stop");
        tasks.setNotice(prompt);
        mc.thePlayer.addChatMessage(new net.minecraft.util.ChatComponentText(prompt));
        return false;
    }

    static boolean review(Minecraft mc, String label, Goal action) {
        if (!begin(mc, List.of(action), label)) return false;
        active.consent(mc, label);
        return true;
    }

    void progressed() {
        clearEstimate();
        pending = null;
        searches.clear();
        checkedOutputs.clear();
        staged.clear();
        deposits.clear();
        expected=null;
        verified=false;
        approved.clear();
    }

    boolean makeRoom(Minecraft mc, int slots) {
        if (ProductionInventory.freeSlots(mc) >= slots) {
            deposits.clear();
            return true;
        }
        if (checkingStorage()) return false;
        var action = SurplusDeposit.forGoal(mc, Math.max(4, slots), deposits, key -> staged.stream().anyMatch(n -> n.matches(key)));
        if (action == null || !deposits.add(action.getChestPos())) {
            finish(zhEn("仓库空间不足或剩余物品需要保留，请腾出背包空位 ", "No room for surplus. Free inventory slots ")
                    + (slots - ProductionInventory.freeSlots(mc)));
        } else if (!tasks.startOperation(zhEn("暂存材料", "Storing spare materials"), action)) {
            finish(tasks.getLastNotice());
        }
        return false;
    }

    Need choose(Minecraft mc, List<Need> options) {
        return options.get(chooseGroup(mc, options.stream().map(List::of).toList()));
    }

    int chooseGroup(Minecraft mc, List<List<Need>> groups) {
        var registry = StationRegistry.get();
        return chooseGroup(groups, registry.collectPlayerInventoryStock(mc.thePlayer),
                registry.collectAvailableStock(mc.thePlayer), dimension == sourceDimension ? sources : List.of());
    }

    /** OR 的一个选项可能包含多种物品。优先整组已备齐、其次能从仓库或已知采集点补齐的选项。 */
    static int chooseGroup(List<List<Need>> groups, Map<ItemKey, Integer> bag, Map<ItemKey, Integer> stock, List<Source> sources) {
        int selected = 0, best = Integer.MAX_VALUE;
        long smallestGap = Long.MAX_VALUE;
        for (int i = 0; i < groups.size(); i++) {
            int rank = 0;
            long gap = 0;
            for (var need : groups.get(i)) {
                gap += need.craft ? need.amount : Math.max(0,need.amount-need.count(stock));
                if (!need.craft && need.count(bag) >= need.amount) continue;
                int cost = !need.craft && need.count(stock) >= need.amount ? 1
                        : !need.craft && sources.stream().anyMatch(s -> need.matches(s.item)) ? 2 : 3;
                rank = Math.max(rank, cost);
            }
            if (rank < best || rank == best && gap < smallestGap) {
                selected = i;
                best = rank;
                smallestGap = gap;
            }
        }
        return selected;
    }

    /** 布局确认后才统计需求。只为本次计划明确指定的采集区启动野外动作。 */
    public static boolean prepareBuild(Minecraft mc, List<GhostProjection> blocks, List<Supply> supplies, Runnable ready) {
        boolean standalone = active == null;
        boolean gathering = !standalone && !active.sources.isEmpty() && active.dimension == active.sourceDimension;
        if (!gathering && supplies.isEmpty() && blocks.stream().noneMatch(g -> "gregtech:gt.blockmachines".equals(g.itemKey.registryId)))
            return false;
        var materials = new java.util.LinkedHashMap<ItemKey, Integer>();
        for (var block : blocks) materials.merge(block.itemKey, 1, Integer::sum);
        var needs = materials.entrySet().stream().map(e -> new Need(e.getKey(), "", e.getValue(), false)).toList();
        Goal prepare = (game, runner) -> {
            for (var supply : supplies) if (!runner.fetch(game, supply)) return;
            var registry = StationRegistry.get();
            var bag = registry.collectPlayerInventoryStock(game.thePlayer);
            if (needs.stream().anyMatch(n -> n.count(bag) < n.amount)) {
                if (runner.checkingStorage()) return;
                // 已经在仓库的方块由建造队列分批取出，不要求整座结构同时放进背包。
                var stock = registry.collectAvailableStock(game.thePlayer);
                for (var need : needs) {
                    if (need.count(stock) < need.amount && !runner.supply(game, need)) return;
                }
            }
            runner.prepareBuild = null;
            if (standalone) cancel();
            ready.run();
        };
        if (standalone) return begin(mc, List.of(prepare), zhEn("准备建造材料", "Preparing building materials"));
        active.prepareBuild = prepare;
        return true;
    }

    boolean checkingStorage() {
        if (indexed) return false;
        indexed = true;
        return tasks.checkPlanStorage() == TaskManager.StockCheck.STARTED;
    }

    boolean fetch(Minecraft mc, Supply supply) {
        int held = supply.held(mc);
        if (held >= supply.amount) return true;
        if (checkingStorage()) return false;
        if (!makeRoom(mc, 1)) return false;
        var search = searches.computeIfAbsent(supply, s -> new StorageSearch(s.candidate, s.verify));
        var action = search.inWorkspace(mc, supply.amount - held);
        if (action == null) {
            finish(zhEn("未备齐 ", "Missing ") + supply.label + " × " + (supply.amount - held));
        } else if (!tasks.startOperation(supply.label, action)) {
            finish(tasks.getLastNotice());
        }
        return false;
    }

    private boolean gather(Minecraft mc, Need material, int missing, boolean smelting) {
        if (dimension != sourceDimension) return false;
        for (var iterator = sources.iterator(); iterator.hasNext();) {
            var source = iterator.next();
            if (!source.supplies(material, smelting)) continue;
            // 同一片田或矿点不反复打转，掉落不足时允许转到下一个来源。
            iterator.remove();
            var demand = new Need(smelting ? source.smelted : source.item, "", missing, false);
            if (source.home != null) {
                pending = null;
                startExcursion(mc, source.home, true, zhEn("采集 ", "Gathering ") + source.item.displayName,
                        game -> source.collect.apply(game, demand));
                return true;
            }
            var action = source.collect.apply(mc, demand);
            if (action == null) continue;
            pending = null;
            if (!tasks.startOperation(zhEn("采集 ", "Gathering ") + source.item.displayName, action))
                finish(tasks.getLastNotice());
            return true;
        }
        return false;
    }

    /** 探索类任务只能借用计划中声明的落点。到访不消耗随后真正采矿需要的来源。 */
    boolean visitDimension(Minecraft mc, int destination, IExecutionStep visit) {
        if (dimension != sourceDimension || destination == dimension) return false;
        for (var source : sources) {
            if (source.home == null || source.home.dimension() != destination) continue;
            startExcursion(mc, source.home, false, visit.getStatusText(), game -> visit);
            return true;
        }
        return false;
    }

    /** 到矿点后才读取露头。回到出发基地并重新查库后，原订单按实际收获继续。 */
    private void startExcursion(Minecraft mc, AgentPlan.Site site, boolean mining, String label,
                                Function<Minecraft, IExecutionStep> onArrival) {
        var origin = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var travel = mining ? SupplyTrip.departForMine(mc, site.name(), site.dimension(), site.landing())
                : SupplyTrip.visitHome(mc, site.name(), site.dimension(), site.landing());
        if (!tasks.startOperation(zhEn("前往矿点 ", "Visiting mine ") + site.name(), travel)) {
            finish(tasks.getLastNotice());
            return;
        }
        excursion = new Goal() {
            private boolean surveyed, returning;

            @Override public void advance(Minecraft game, GoalRunner runner) {
                if (returning) {
                    excursion = null;
                    if (dimension != sourceDimension || origin.distSq(InputOverrideHandler.getPlayerFeet(game.thePlayer)) > 64 * 64)
                        finish(zhEn("已回家，离原工作区太远，任务已停止", "Returned home outside the starting workspace. Stopped"));
                    return;
                }
                if (!surveyed) {
                    surveyed = true;
                    var action = onArrival.apply(game);
                    if (action != null) {
                        if (!tasks.startOperation(label, action)) finish(tasks.getLastNotice());
                        return;
                    }
                    FailureLog.event(zhEn("矿点没有可见矿石 ", "No exposed ore at ") + site.name());
                }
                returning = true;
                String heading = mining ? zhEn("回家卸货", "Returning with cargo") : zhEn("返回基地", "Returning home");
                if (!tasks.startOperation(heading, SupplyTrip.returnHome(game, mining)))
                    finish(tasks.getLastNotice());
            }
        };
    }

    /** 分批合成时，最后一件已进背包，任务书的进度包可能还在路上。 */
    boolean awaitingCraftCredit(Minecraft mc, List<Need> remaining) {
        if (pending == null || !pending.craft) return false;
        var crafted = pending;
        int gain = crafted.count(StationRegistry.get().collectPlayerInventoryStock(mc.thePlayer)) - previous;
        if (gain <= 0) return false;
        pending = null;
        return remaining.stream().anyMatch(n -> n.craft && n.key.equals(crafted.key) && n.amount > crafted.amount - gain);
    }

    private boolean collectOutput(Minecraft mc, ItemKey item, int missing) {
        var recipes = InGameRecipeSource.get();
        if (item.isFluid() || !recipes.isIndexed() || !checkedOutputs.add(item)) return false;
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var available = StationRegistry.get().getStationsSortedByDistance(feet);
        var route = MachineVisitAction.sources(item, available, recipes).stream()
                .filter(s -> MachineVisitAction.allowed(mc, s, true)).toList();
        if (route.isEmpty()) return false;
        var action = new MachineVisitAction(route, item, missing);
        if (!tasks.startOperation(action.getStatusText(), action)) finish(tasks.getLastNotice());
        return true;
    }

    /** 合成任务要求新产出，收集任务优先取库存。计数依据为服务端同步的背包和任务进度。 */
    boolean supply(Minecraft mc, Need need) {
        staged.add(need);
        var registry = StationRegistry.get();
        var bag = registry.collectPlayerInventoryStock(mc.thePlayer);
        int held = need.count(bag);
        int missing = need.craft ? need.amount : need.amount - held;
        if (missing <= 0) {
            if (need.equals(pending)) pending = null;
            if (need.equals(planning)) clearEstimate();
            return true;
        }
        if (checkingStorage()) return false;
        if (need.equals(pending) && need.craft && held > previous) return true;
        if (need.equals(pending) && held <= previous) {
            finish(zhEn("未收到 ", "No progress for ") + need.key.displayName + "  " + tasks.getLastNotice());
            return false;
        }
        if (!makeRoom(mc, 1)) return false;
        if (need.equals(planning)) {
            if (!estimate.isDone()) return false;
            var plan = estimate.join();
            clearEstimate();
            if (!plan.success) {
                for (var gap : plan.missing) {
                    if (gap.item != null && !gap.stationMissing && gap.missingCount > 0
                            && !gap.unavailablePin() && !gap.missingPattern() && collectOutput(mc, gap.item, gap.missingCount)) return false;
                }
                boolean missingMaterial = false;
                for (var shortage : plan.missing) {
                    if (shortage.item != null && !shortage.stationMissing && shortage.missingCount > 0
                            && !shortage.unavailablePin() && !shortage.missingPattern()) {
                        missingMaterial = true;
                        var part = new Need(shortage.item, "", shortage.missingCount, false);
                        if (sources.stream().anyMatch(s -> s.supplies(need, true))) {
                            var raw = ItemKeyAdapter.toStack(part.key);
                            var output = raw == null ? null : net.minecraft.item.crafting.FurnaceRecipes.smelting().getSmeltingResult(raw);
                            if (output != null && need.matches(ItemKeyAdapter.fromStack(output))
                                    && gather(mc, need, (int) Math.min(missing, (long) part.amount * output.stackSize), true))
                                return false;
                        }
                        if (gather(mc, part, part.amount, false) || gather(mc, part, part.amount, true)) return false;
                    }
                }
                if (missingMaterial && gather(mc, need, missing, true)) return false;
                (prepareBuild == null ? goals.get(step) : prepareBuild).shortage(this, plan.summary);
                return false;
            }
            var pins = ProductionQueue.get().getEffectivePinnedRecipes(need.key, plan.targetCount);
            if (ProductionQueue.lookupPinnedValue(pins, need.key) == null) {
                for (var option : OutputOpportunity.find(plan,InGameRecipeSource.get(),checkedOutputs)) {
                    if (collectOutput(mc, option.item(),option.missing())) return false;
                }
            }
            pending = need;
            previous = held;
            if (!tasks.enqueueOrStart(need.key, ItemKeyAdapter.toStack(need.key), plan.targetCount, null))
                finish(tasks.getLastNotice());
            else pendingOrder = tasks.pendingOrderId();
            return false;
        }
        clearEstimate();
        registry.scanAroundPlayer();
        var stock = registry.collectAvailableStock(mc.thePlayer);
        if (!need.craft) for (var entry : stock.entrySet()) {
            int available = entry.getValue() - bag.getOrDefault(entry.getKey(), 0);
            if (available <= 0 || !need.matches(entry.getKey())) continue;
            pending = need;
            previous = held;
            if (!tasks.startFetchFromStorage(entry.getKey(), Math.min(available, missing))) finish(tasks.getLastNotice());
            return false;
        }
        if (!need.craft && (collectOutput(mc, need.key, missing) || gather(mc, need, missing, false))) return false;
        int batch = Math.min(missing, 64);
        planning = need;
        estimate = tasks.planGoal(mc, need.key, batch, stock);
        tasks.setNotice(zhEn("检查用料 ", "Checking materials for ") + need.key.displayName);
        return false;
    }
}
