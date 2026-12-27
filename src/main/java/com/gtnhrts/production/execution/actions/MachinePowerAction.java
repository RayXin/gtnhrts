package com.gtnhrts.production.execution.actions;

import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.gui.ContainerSlotAdapter;
import com.gtnhrts.production.execution.gui.GuiClickDriver;
import com.gtnhrts.production.execution.gui.MachineBattery;
import com.gtnhrts.world.StationType;
import com.gtnhrts.world.StorageAccessConfig;
import com.gtnhrts.world.WorldStation;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 只给指定公共机器装电池，保留有电的电池和配方槽。 */
public final class MachinePowerAction implements IExecutionStep {
    private final WorldStation station;
    private final WalkAndOpenAction walk;
    private final GuiClickDriver clicks = new GuiClickDriver();
    private Container window;
    private TileEntity host;
    private MachineBattery battery;
    private int sync;
    private String error = "";
    private boolean powered, needsBattery, depleted;

    public MachinePowerAction(WorldStation station) {
        this.station = station;
        walk = new WalkAndOpenAction(station.pos, station.displayName);
    }

    public boolean needsBattery() { return needsBattery; }
    public boolean depleted() { return depleted; }
    public int tier() { return station.tier; }

    @Override public Status tick(Minecraft mc) {
        var pos = station.pos;
        var access = StorageAccessConfig.get();
        var tile = mc.theWorld.getTileEntity(pos.x, pos.y, pos.z);
        if (station.type != StationType.GT_SINGLEBLOCK || !access.canPutDirectly(pos)
                || !access.isPublicStationPermitted(station, InputOverrideHandler.getPlayerFeet(mc.thePlayer))
                || !(tile instanceof IGregTechTileEntity gt) || gt.getMetaTileID() != station.metaTileId
                || !(gt.getMetaTileEntity() instanceof MTEBasicMachine machine) || machine.isSteampowered())
            return fail(zhEn("只能为公共电力机器供电", "Select a public electric machine"));
        if (window == null) {
            var status = walk.tick(mc);
            if (status == Status.FAILED) return fail(walk.getFailureReason());
            if (status != Status.DONE) return status;
            host = tile;
            window = HeadlessContainerHelper.getOpenServerContainer(mc);
        }
        if (window == null || host != tile || window != HeadlessContainerHelper.getOpenServerContainer(mc)
                || HeadlessContainerHelper.isPlayerOwnedWindow(mc) || !IdleOutputCleanup.matchesWindow(mc, window, pos))
            return fail(zhEn("机器窗口已改变，请核对电池", "Machine window changed. Check battery"));
        if (++sync < 5) return Status.RUNNING;
        var slots = ContainerSlotAdapter.inspect(window, station, host);
        if (battery == null) {
            var port = slots.batterySlot;
            // 机器已有带电电池时保留原件。确认确实缺电才去仓库，不先搬走备用电池。
            depleted = MachineBattery.depleted(port, station.tier);
            if (port != null && (!port.getHasStack() || depleted)
                    && (depleted && slots.playerSlots.stream().allMatch(net.minecraft.inventory.Slot::getHasStack)
                    || slots.playerSlots.stream().noneMatch(s -> MachineBattery.charged(s.getStack(), station.tier, 1)
                    && port.isItemValid(s.getStack()) && s.canTakeStack(mc.thePlayer)))) {
                needsBattery = true;
                HeadlessContainerHelper.closeServerContainerSafely(mc);
                return Status.DONE;
            }
            battery = MachineBattery.replacement(mc, slots, station.tier, stack -> true);
            if (battery == null) battery = new MachineBattery();
        }
        var result = battery.install(mc, window, slots, clicks, station.tier, 1);
        if (result == Status.FAILED) return fail(battery.error());
        if (result == Status.RUNNING) return result;
        powered = true;
        HeadlessContainerHelper.closeServerContainerSafely(mc);
        return Status.DONE;
    }

    private Status fail(String reason) { error = reason; return Status.FAILED; }
    @Override public String getFailureReason() { return error; }
    @Override public String getStatusText() {
        if (needsBattery) return zhEn("寻找同电压的已充电电池", "Looking for a charged battery of the same tier");
        return (powered ? zhEn("已装入电池 ", "Battery installed in ") : zhEn("安装电池 ", "Installing battery in ")) + station.displayName;
    }
    @Override public void cancel(Minecraft mc) {
        clicks.clear();
        walk.cancel(mc);
        if (mc != null && mc.thePlayer != null && window != null && window == HeadlessContainerHelper.getOpenServerContainer(mc))
            HeadlessContainerHelper.closeServerContainerSafely(mc);
    }
}
