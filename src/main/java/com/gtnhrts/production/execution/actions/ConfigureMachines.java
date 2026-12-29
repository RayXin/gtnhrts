package com.gtnhrts.production.execution.actions;

import com.gtnhrts.FailureLog;
import com.gtnhrts.building.projection.GhostProjection;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.GtMachineInspector;
import com.gtnhrts.world.MachineSurvey;
import com.gtnhrts.world.MachineSurvey.Change;
import com.gtnhrts.world.MachineSurvey.Reading;
import net.minecraft.client.Minecraft;

import java.util.List;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 一次只操作一台。先比对预览时的配置，每次写完都重新开窗，包括覆盖板。 */
public final class ConfigureMachines implements IExecutionStep {
    private enum Phase { CHECK, APPLY, VERIFY }
    private Phase phase = Phase.CHECK;
    private final List<Change> changes;
    private int index;
    private IExecutionStep step;
    private GhostProjection projection;
    private String failure = "";

    public ConfigureMachines(List<Change> changes) {
        this.changes = changes.stream().filter(Change::needed).toList();
        if (this.changes.isEmpty()) throw new IllegalArgumentException("No changes");
    }

    public static String conflict(Change change, Reading current) {
        if (current == null || current.meta() != change.machine().metaTileId
                || !current.pos().equals(change.machine().pos) || !MachineSurvey.same(current.settings(), change.before()))
            return zhEn("配置已变，请重新读取", "Settings changed. Read again");
        if (current.running()) return zhEn("还在加工，请等机器停下", "Wait for the machine to stop");
        if (!MachineSurvey.sameCovers(change.before(), change.after()))
            return zhEn("覆盖板位置或型号不同，请先核对实物", "Cover layout differs. Check installed covers");
        if (!current.inputs().isEmpty() || current.tanks().stream().anyMatch(t -> t.input() && t.amount() > 0))
            return zhEn("输入槽有余料，请先核对并取回", "Clear the remaining inputs first");
        if (change.after().setup().items && !current.outputs().isEmpty()
                || change.after().setup().fluids && current.tanks().stream().anyMatch(t -> !t.input() && t.amount() > 0))
            return zhEn("请先收取旧产物，以免改向后送错位置", "Collect old output before enabling transfer");
        return "";
    }

    @Override public Status tick(Minecraft mc) {
        if (index == changes.size()) return Status.DONE;
        var change = changes.get(index);
        var machine = change.machine();
        var pos = machine.pos;
        if (!MachineVisitAction.allowed(mc, machine, true)) return fail(zhEn("机器不可用或已被专线占用", "Unavailable or dedicated"));
        if (step == null) step = phase == Phase.APPLY ? new BlueprintAssemblyAction(projection)
                : new MachineVisitAction(List.of(machine));
        if (phase == Phase.APPLY && GtMachineInspector.isMachineActive(mc.theWorld.getTileEntity(pos.x, pos.y, pos.z)))
            return fail(zhEn("机器开始加工，已暂停修改", "Machine started processing. Stopped"));
        var status = step.tick(mc);
        if (status == Status.FAILED) return fail(step.getFailureReason());
        if (status != Status.DONE) return status;
        step = null;
        switch (phase) {
            case CHECK -> {
                var current = MachineSurvey.last(machine);
                String reason = conflict(change, current);
                if (!reason.isEmpty()) return fail(reason);
                var item = ItemKey.of("gregtech:gt.blockmachines", machine.metaTileId, machine.displayName);
                var prototype = ItemKeyAdapter.toStack(item);
                if (prototype == null) return fail(zhEn("未识别机器型号", "Machine type unknown"));
                projection = new GhostProjection(pos, item, prototype, change.after().front(),
                        machine.displayName, mc.thePlayer.dimension);
                projection.setup = change.after().setup();
                MachineSurvey.remember(change);
                MachineSurvey.forget(pos);
                phase = Phase.APPLY;
            }
            case APPLY -> {
                if (!projection.needsBaseConfig() && projection.nextCover() == null) phase = Phase.VERIFY;
            }
            case VERIFY -> {
                var updated = MachineSurvey.last(machine);
                if (updated == null || !MachineSurvey.same(change.after(), updated.settings()))
                    return fail(zhEn("配置与预览不一致，已停止后续操作", "Read-back differs. Batch stopped"));
                FailureLog.event(zhEn("配置已核对 ", "Verified settings ") + machine.displayName + " " + pos);
                index++;
                projection = null;
                phase = Phase.CHECK;
            }
        }
        return index == changes.size() ? Status.DONE : Status.RUNNING;
    }

    private Status fail(String reason) {
        failure = changes.get(index).machine().pos + " " + reason + zhEn(" · 已核对 ", " · Verified ") + index;
        return Status.FAILED;
    }

    @Override public void cancel(Minecraft mc) { if (step != null) step.cancel(mc); }
    @Override public String getFailureReason() { return failure; }

    @Override public String getStatusText() {
        if (index == changes.size()) return zhEn("配置已回读 ", "Settings verified ") + index;
        var action = switch (phase) {
            case CHECK -> zhEn("检查旧配置", "Comparing");
            case APPLY -> zhEn("写入配置", "Configuring");
            case VERIFY -> zhEn("重新开窗核对", "Verifying");
        };
        return action + " " + (index + 1) + "/" + changes.size() + " " + changes.get(index).machine().pos;
    }
}
