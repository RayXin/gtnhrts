package com.gtnhrts.production.execution;

import com.gtnhrts.client.RtsI18n;
import com.gtnhrts.production.execution.actions.CraftStationAction;
import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.production.execution.actions.StorageDepositAction;
import com.gtnhrts.production.execution.actions.StorageFetchAction;
import com.gtnhrts.production.recipe.ProductionPlan;
import com.gtnhrts.production.recipe.ProductionTimeline;
import com.gtnhrts.world.BlockPos3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.gtnhrts.client.RtsI18n.zhEn;
import static com.gtnhrts.production.recipe.ProductionTimeline.State.*;

/** 工序号从 1 开始，0 表示当前动作不属于某一道工序。快照只使用执行器已经采到的数据。 */
public record JobProgress(int done, int focus, String operation, List<Stage> stages, List<Stage> upcoming,
                          List<Machine> machines, long remainingTicks, boolean overdue, boolean dispatchPaused) {
    public record Stage(int number, String station, String product, int target, boolean fluid,
                        ProductionTimeline.Step time, String dependencies, long startAfter) {
        public String output() { return product + (fluid ? " " + target + " L" : " ×" + target); }
    }

    /** 共用输出仓的机组只有一份收货量，各控制器保留自己的位置和运转状态。 */
    public record Machine(Stage stage, String name, String position, String status, boolean active, boolean shared) {}

    static JobProgress capture(ProductionPlan plan, ProductionTimeline timeline, Map<Integer, ActiveMachineRun> runs,
                               Map<Integer, BlockPos3> melts, long tick, int focus, IExecutionStep action,
                               String phase, boolean dispatchPaused) {
        if (action instanceof StorageFetchAction fetch && fetch.getRequestingStage() >= 0)
            focus = fetch.getRequestingStage();
        var stages = new ArrayList<Stage>(plan.stages.size());
        var machines = new ArrayList<Machine>();
        var upcoming = new ArrayList<Stage>();
        var foreground = action instanceof IExecutionStep.FluidCollector collector ? collector.getRun() : null;
        int done = 0;
        for (int i = 0; i < plan.stages.size(); i++) {
            var planned = plan.stages.get(i);
            var time = timeline.step(i);
            var run = runs.get(i);
            if (run == null && foreground != null && foreground.stage.stageIndex == i) run = foreground;
            var station = run != null ? run.assignedStation : i == focus && action instanceof CraftStationAction craft
                    ? craft.getStation() : planned.station;
            var name = station == null ? RtsI18n.machineName(planned.recipe.machineId) : station.displayName;
            var output = planned.recipe.primaryOutput;
            String deps = time.state() != PENDING ? "" : planned.dependsOn.stream()
                    .filter(d -> d >= 0 && d < stages.size() && timeline.step(d).state() != DONE)
                    .sorted().map(d -> "#" + (d + 1)).collect(Collectors.joining(", "));
            var stage = new Stage(i + 1, name, output.displayName, planned.expectedOutputCount,
                    output.isFluid() || output.isSmelteryFluid(), time, deps, timeline.startAfterTicks(i));
            stages.add(stage);
            if (time.state() == DONE) {
                done++;
            } else if (run != null && run.assignedStation != null) {
                for (int m = 0; m < run.controllerCount(); m++) {
                    var member = run.parallel == null ? run.assignedStation : run.parallel.members.get(m);
                    boolean active = run.memberActive(m);
                    machines.add(new Machine(stage, member.displayName, TaskReport.position(member.pos),
                            status(run, active, tick), active, run.controllerCount() > 1));
                }
            } else if (melts.containsKey(i)) {
                machines.add(new Machine(stage, name, TaskReport.position(melts.get(i)), zhEn("熔化中", "Melting"), true, false));
            } else if (time.state() == PENDING && i != focus) {
                upcoming.add(stage);
            }
        }
        upcoming.sort(Comparator.comparingLong(Stage::startAfter));
        int current = focus >= 0 && focus < stages.size() ? focus + 1 : 0;
        String op = "";
        if (action instanceof StorageFetchAction fetch) op = TaskReport.join(zhEn("取料", "Fetch"), fetch.requestedMaterial());
        else if (action instanceof StorageDepositAction) op = zhEn("存入仓库", "Deposit");
        else if (current > 0) {
            var stage = stages.get(focus);
            String verb = !phase.isBlank() ? phase
                    : action instanceof CraftStationAction ? zhEn("合成", "Craft") : stage.station;
            op = verb + " · " + stage.output();
        }
        return new JobProgress(done, current, op, List.copyOf(stages), List.copyOf(upcoming),
                List.copyOf(machines), timeline.remainingTicks(), timeline.overdue(), dispatchPaused);
    }

    private static String status(ActiveMachineRun run, boolean active, long tick) {
        if (run.outputBlockedByInventory) return zhEn("背包已满", "Inventory full");
        if (run.waitingForCellsVisits > 0) return zhEn("缺空容器", "Need containers");
        if (run.unlitFurnaceInputs > 0 && !active) return zhEn("尚未点火", "Unlit");
        if (active) return zhEn("加工中", "Running");
        if (run.isComplete()) return zhEn("收尾中", "Finishing");
        if (!run.loadedOnce) return zhEn("待投料", "Loading");
        if (run.hasRemainingInputsToLoad()) return zhEn("待补料", "Refill");
        if (run.controllerCount() > 1) return zhEn("未见运转", "Idle");
        long check = run.ticksToOutputCheck(tick);
        if (check == 0) return zhEn("待验货", "Check output");
        if (check > 0) return (1 + (check - 1) / 20) + zhEn(" 秒后验货", "s to check");
        return zhEn("等待出料", "Awaiting output");
    }
}
