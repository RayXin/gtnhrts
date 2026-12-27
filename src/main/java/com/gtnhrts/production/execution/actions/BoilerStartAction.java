package com.gtnhrts.production.execution.actions;

import com.cleanroommc.modularui.screen.ModularContainer;
import com.cleanroommc.modularui.value.sync.FloatSyncValue;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.gui.ContainerSlotAdapter;
import com.gtnhrts.production.execution.gui.FluidGuiHelper;
import com.gtnhrts.production.execution.gui.GuiClickDriver;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.util.GTModHandler;
import gregtech.common.tileentities.boilers.MTEBoilerBronze;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.tileentity.TileEntity;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 小型燃煤锅炉只点火一次。热锅炉失水后补水会爆炸，温度和水量取自服务器同步的面板。 */
public final class BoilerStartAction implements IExecutionStep {
    private enum Phase { INSPECT, WATER, BUCKET, WARMING, DONE }
    public enum Supply { NONE, FUEL, WATER_AND_FUEL }

    private final BlockPos3 pos;
    private final ItemKey water, fuel;
    private final int fuelCount;
    private final WalkAndOpenAction walk;
    private final GuiClickDriver clicks = new GuiClickDriver();
    private Phase phase = Phase.INSPECT;
    private Container window;
    private TileEntity host;
    private int ticks, initialWater, temperature;
    private Supply supply;
    private String error = "";

    public BoilerStartAction(BlockPos3 pos, ItemKey water, ItemKey fuel, int fuelCount) {
        this.pos = pos;
        this.water = water;
        this.fuel = fuel;
        this.fuelCount = fuelCount;
        walk = new WalkAndOpenAction(pos, zhEn("小型燃煤锅炉", "Small Coal Boiler"));
    }

    public static BoilerStartAction inspect(BlockPos3 pos) {
        return new BoilerStartAction(pos, null, null, 0);
    }

    public Supply supply() { return supply; }

    public static boolean available(Minecraft mc, BlockPos3 pos) {
        var access = StorageAccessConfig.get();
        return mc.theWorld.getTileEntity(pos.x, pos.y, pos.z) instanceof IGregTechTileEntity gt
                && gt.getMetaTileID() == 100 && gt.getMetaTileEntity() instanceof MTEBoilerBronze
                && access.machineRule(pos) == StorageAccessConfig.MachineRule.WHITELIST && access.canPutDirectly(pos)
                && access.isStationPermitted(pos, InputOverrideHandler.getPlayerFeet(mc.thePlayer));
    }

    static int degrees(float heat) {
        return heat > 0 && heat <= 1 ? Math.round(heat * 500) : -1;
    }

    static boolean mayFill(int degrees, boolean active, boolean hasFuel) {
        return degrees > 0 && degrees < 100 && !active && !hasFuel;
    }

    static Supply needed(int degrees, boolean active, boolean hasFuel, int water) {
        if (degrees <= 0 || water < 0) return null;
        if (!mayFill(degrees, active, hasFuel)) return water < 500 ? null : Supply.NONE;
        return water < 1000 ? Supply.WATER_AND_FUEL : Supply.FUEL;
    }

    private Slot machineSlot(int index) {
        for (Slot s : window.inventorySlots) {
            if (!ContainerSlotAdapter.isPlayerInventorySlot(s) && s.getSlotIndex() == index) return s;
        }
        return null;
    }

    private Status feed(Minecraft mc, ItemKey key, Slot dest, Phase next) {
        int amount = next == Phase.WARMING ? fuelCount : 1;
        for (Slot s : window.inventorySlots) {
            if (!ContainerSlotAdapter.isPlayerInventorySlot(s)
                    || !s.getHasStack() || s.getStack().stackSize < amount || !ItemKeyAdapter.stackMatches(s.getStack(), key)
                    || !s.canTakeStack(mc.thePlayer) || !dest.isItemValid(s.getStack())) continue;
            clicks.enqueueMoveExact(window, s, dest, amount);
            phase = next;
            ticks = 0;
            return Status.RUNNING;
        }
        return fail(zhEn("未找到可放入锅炉的 ", "No usable boiler input for ") + key.displayName);
    }

    @Override public Status tick(Minecraft mc) {
        if (!available(mc, pos)) return fail(zhEn("请检查公共锅炉和权限", "Check the public boiler and access"));
        var tile = mc.theWorld.getTileEntity(pos.x, pos.y, pos.z);
        if (window == null) {
            var state = walk.tick(mc);
            if (state == Status.FAILED) return fail(walk.getFailureReason());
            if (state != Status.DONE) return state;
            host = tile;
            window = HeadlessContainerHelper.getOpenServerContainer(mc);
        }
        if (!(window instanceof ModularContainer gui) || window != HeadlessContainerHelper.getOpenServerContainer(mc)
                || host != tile || HeadlessContainerHelper.isPlayerOwnedWindow(mc) || !IdleOutputCleanup.matchesWindow(mc, window, pos))
            return fail(zhEn("锅炉窗口已变化", "Boiler window changed"));
        if (!clicks.isIdle() || !clicks.ensureCursorEmpty(mc, window)) {
            clicks.tick(mc);
            return Status.RUNNING;
        }
        if (++ticks < 5) return Status.RUNNING;
        var panel = gui.getSyncManager().getMainPSM();
        var heat = panel == null ? null : panel.findSyncHandlerNullable("heat", FloatSyncValue.class);
        temperature = heat == null ? -1 : degrees(heat.getFloatValue());
        var tanks = FluidGuiHelper.findFluidHandlers(window);
        Slot input = machineSlot(0), output = machineSlot(1), furnace = machineSlot(2);
        if (temperature <= 0 || tanks.size() < 2 || input == null || output == null || furnace == null)
            return ticks < 80 ? Status.RUNNING : fail(zhEn("无法确认锅炉温度、水箱或槽位", "Cannot verify boiler temperature, tanks or slots"));
        int level = 0;
        for (var tank : tanks) {
            var fluid = tank.getValue();
            if (fluid != null && GTModHandler.isWater(fluid)) level += fluid.amount;
        }
        boolean active = ((IGregTechTileEntity) host).isActive();
        // 只观察余热时，锅炉可能在下一次耗水前降到沸点以下。已投过煤的实例不得再次点火。
        if (phase == Phase.WARMING && supply == Supply.NONE && mayFill(temperature, active, furnace.getHasStack())) {
            phase = Phase.INSPECT;
            ticks = 0;
        }
        if (phase == Phase.WARMING) {
            if (temperature >= 100 && level < initialWater && level > 0) {
                phase = Phase.DONE;
                HeadlessContainerHelper.closeServerContainerSafely(mc);
                return Status.DONE;
            }
            if (level < 500 || ticks > 3600)
                return fail(zhEn("未确认产汽，已停止加料，请检查锅炉", "Steam unconfirmed. Check the boiler before refueling"));
            return Status.RUNNING;
        }
        if (ticks > 120) return fail(zhEn("加水或取回容器未确认，请检查锅炉", "Check boiler water and the returned container"));
        if (phase == Phase.WATER) {
            if (level < 1000 || input.getHasStack() || !output.getHasStack()) return Status.RUNNING;
            clicks.enqueueShiftClick(window, output.slotNumber);
            phase = Phase.BUCKET;
            ticks = 0;
            return Status.RUNNING;
        }
        if (phase == Phase.BUCKET && output.getHasStack()) return Status.RUNNING;
        supply = needed(temperature, active, furnace.getHasStack(), level);
        if (supply == null)
            return fail(zhEn("锅炉热且水位过低，请等熄火并冷却", "Low water in a hot boiler. Wait for it to cool"));
        if (supply == Supply.NONE) {
            initialWater = level;
            phase = Phase.WARMING;
            ticks = 0;
            return Status.RUNNING;
        }
        if (input.getHasStack() || output.getHasStack())
            return fail(zhEn("锅炉已有容器，请先取回", "Remove existing containers from the boiler"));
        if (fuelCount == 0) {
            HeadlessContainerHelper.closeServerContainerSafely(mc);
            return Status.DONE;
        }
        if (level < 1000) {
            if (phase != Phase.INSPECT || water == null)
                return fail(zhEn("锅炉水量有变，未点火", "Water level changed. Not igniting"));
            return feed(mc, water, input, Phase.WATER);
        }
        initialWater = level;
        return feed(mc, fuel, furnace, Phase.WARMING);
    }

    private Status fail(String reason) { error = reason; return Status.FAILED; }
    @Override public String getFailureReason() { return error; }
    @Override public String getStatusText() {
        return switch (phase) {
            case INSPECT -> zhEn("检查小型燃煤锅炉", "Checking small coal boiler");
            case WATER, BUCKET -> zhEn("锅炉补水并取回容器", "Filling boiler and recovering container");
            case WARMING -> zhEn("等待锅炉产汽 ", "Waiting for steam ") + temperature + " °C";
            case DONE -> zhEn("小型燃煤锅炉已产汽", "Small coal boiler producing steam");
        };
    }
    @Override public void cancel(Minecraft mc) {
        clicks.clear();
        walk.cancel(mc);
        if (mc != null && mc.thePlayer != null && window != null && window == HeadlessContainerHelper.getOpenServerContainer(mc))
            HeadlessContainerHelper.closeServerContainerSafely(mc);
    }
}
