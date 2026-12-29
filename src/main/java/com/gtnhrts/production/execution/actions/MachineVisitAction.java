package com.gtnhrts.production.execution.actions;

import com.gtnhrts.FailureLog;
import com.gtnhrts.building.projection.BlueprintMachineConfig;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.HotItemSafetyHelper;
import com.gtnhrts.production.execution.gui.ContainerSlotAdapter;
import com.gtnhrts.production.execution.gui.GuiClickDriver;
import com.gtnhrts.production.lines.ProductionLine;
import com.gtnhrts.production.lines.ProductionLineStore;
import com.gtnhrts.production.recipe.IRecipeSource;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.GtMachineInspector;
import com.gtnhrts.world.MachineSurvey;
import com.gtnhrts.world.StationType;
import com.gtnhrts.world.StorageAccessConfig;
import com.gtnhrts.world.WorldStation;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;

import java.util.List;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 从同步窗口查库存。取料只动指定物品的输出槽，先看出料减少，再看背包增量。 */
public final class MachineVisitAction implements IExecutionStep {
    private final List<WorldStation> route;
    private final ItemKey wanted;
    private final GuiClickDriver clicks = new GuiClickDriver();
    private int remaining, index, settle, received;
    private IExecutionStep visit;
    private MachineSurvey.Reading reading;
    private MachineSurvey.Settings settings;
    private NBTTagCompound config;
    private Container window;
    private ItemStack pending;
    private int playerBefore, outputBefore, transfer, wait;
    private String failure = "";
    private int withoutSettings;

    public MachineVisitAction(List<WorldStation> route) { this(route, null, 0); }

    public MachineVisitAction(List<WorldStation> route, ItemKey wanted, int limit) {
        if (route.isEmpty() || wanted != null && (limit < 1 || wanted.isFluid())) throw new IllegalArgumentException();
        this.route = List.copyOf(route);
        this.wanted = wanted;
        this.remaining = limit;
    }

    public static boolean inspectable(WorldStation station) {
        return switch (station.type) {
            case VANILLA_FURNACE, RAILCRAFT_COKE_OVEN, GT_SINGLEBLOCK, ENDER_IO -> true;
            default -> false;
        };
    }

    public static List<WorldStation> sources(ItemKey item, List<WorldStation> available, IRecipeSource recipes) {
        if (item == null || item.isFluid()) return List.of();
        var methods = recipes.enabledProductionRecipes(item).stream()
                .filter(r -> r.isMachineRecipe() && item.matches(r.primaryOutput)).toList();
        return available.stream().filter(MachineVisitAction::inspectable)
                .filter(s -> s.setup.equals(ProductionLine.Setup.AUTO))
                .filter(s -> {
                    var seen = MachineSurvey.last(s);
                    return seen != null && seen.outputs().keySet().stream().anyMatch(item::matches)
                            || methods.stream().anyMatch(r -> s.supportsMachine(r.machineId, r.minTier));
                }).toList();
    }

    public static boolean allowed(Minecraft mc, WorldStation s, boolean pickup) {
        if (mc.theWorld == null || mc.thePlayer == null || !inspectable(s)
                || !mc.theWorld.blockExists(s.pos.x, s.pos.y, s.pos.z)) return false;
        var feet = InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        if (!StorageAccessConfig.get().isPublicStationPermitted(s, feet)) return false;
        if (pickup && ProductionLineStore.get().machineLine(s.pos) != null) return false;
        var tile = mc.theWorld.getTileEntity(s.pos.x, s.pos.y, s.pos.z);
        if (tile == null || tile.isInvalid()) return false;
        if (s.type == StationType.GT_SINGLEBLOCK)
            return tile instanceof gregtech.api.interfaces.tileentity.IGregTechTileEntity gt
                    && gt.getMetaTileID() == s.metaTileId && gt.getMetaTileEntity() != null;
        return switch (s.type) {
            case VANILLA_FURNACE -> tile instanceof net.minecraft.tileentity.TileEntityFurnace;
            case ENDER_IO -> com.gtnhrts.world.EnderIoMachine.forTile(tile) != null;
            case RAILCRAFT_COKE_OVEN -> tile.getClass().getSimpleName().contains("CokeOven");
            default -> false;
        };
    }

    @Override public Status tick(Minecraft mc) {
        if (index == route.size()) return Status.DONE;
        var station = route.get(index);
        if (!allowed(mc, station, wanted != null))
            return fail(zhEn("机器已更换、超出范围或被专线占用","Machine changed, unavailable or dedicated"));
        var p = station.pos;
        var tile = mc.theWorld.getTileEntity(p.x, p.y, p.z);
        if (visit == null) {
            var previous = MachineSurvey.last(station);
            settings = previous == null ? null : previous.settings();
            if (wanted == null && BlueprintMachineConfig.needsGui(tile)) {
                config = new NBTTagCompound();
                config.setInteger("mID", station.metaTileId);
                var read = new BlueprintReadAction(mc.theWorld, (te, open) ->
                        reading = MachineSurvey.read(station, open, te, ContainerSlotAdapter.inspect(open, station, te)));
                try {
                    read.collect(tile, config);
                    visit = read;
                } catch (IllegalStateException unavailable) {
                    // 朝向或覆盖板未同步仍可观察槽位，但不能沿用旧配置去改动机器。
                    FailureLog.event(unavailable.getMessage());
                    config = null;
                    settings = null;
                    withoutSettings++;
                    visit = new WalkAndOpenAction(p, station.displayName);
                }
            } else {
                visit = new WalkAndOpenAction(p, station.displayName);
            }
        }
        if (window == null) {
            Status status = visit.tick(mc);
            if (status == Status.FAILED) return fail(visit.getFailureReason());
            if (status != Status.DONE) return status;
            if (config != null) {
                if (reading == null) return fail(zhEn("机器窗口没有同步", "No machine data received"));
                MachineSurvey.save(reading, MachineSurvey.Settings.read(config));
                return next();
            }
            window = HeadlessContainerHelper.getOpenServerContainer(mc);
            settle = 5;
        }
        var open = HeadlessContainerHelper.getOpenServerContainer(mc);
        if (open == null || open != window || !IdleOutputCleanup.matchesWindow(mc, open, p))
            return fail(zhEn("机器窗口发生变化，请重新检查", "Machine window changed, check again"));
        if (settle-- > 0) return Status.RUNNING;
        if (!clicks.isIdle() || !clicks.ensureCursorEmpty(mc, open)) {
            clicks.tick(mc);
            return Status.RUNNING;
        }
        var slots = ContainerSlotAdapter.inspect(open, station, tile);
        if (pending != null) {
            if (++wait < 4) return Status.RUNNING;
            int gain = count(slots.playerSlots) - playerBefore;
            int loss = outputBefore - count(slots.machineOutputSlots);
            if (!IdleOutputCleanup.transferConfirmed(gain, loss, transfer)) {
                if (wait < 30) return Status.RUNNING;
                return fail(zhEn("未能核对出料和背包，已停止取料","Output transfer unconfirmed"));
            }
            received += gain;
            remaining -= gain;
            FailureLog.event(zhEn("收取出料 ", "Collected output ") + p + " " + pending.getDisplayName()
                    + " × " + gain + zhEn("，还缺 ", ", still needed ") + remaining);
            pending = null;
        }
        MachineSurvey.save(MachineSurvey.read(station, open, tile, slots), settings);
        if (remaining > 0) for (Slot slot : slots.machineOutputSlots) {
            var stack = slot.getStack();
            if (stack == null || !wanted.matches(ItemKeyAdapter.fromStack(stack))) continue;
            if (!slot.canTakeStack(mc.thePlayer) || !HotItemSafetyHelper.isPlayerProtectedAgainst(mc.thePlayer, stack))
                return fail(zhEn("不能取出该物品，请检查权限和防护装备", "Check access and heat protection"));
            Slot dest = MachineProcessAction.findPlayerDestinationSlot(slots, stack);
            transfer = OutputPickup.amount(slot, dest, remaining);
            if (transfer <= 0) return fail(zhEn("无法只取所需数量，请腾出空间或手动取出", "Cannot split safely, free a slot or collect manually"));
            MachineSurvey.forget(p);
            pending = stack.copy();
            playerBefore = count(slots.playerSlots);
            outputBefore = count(slots.machineOutputSlots);
            wait = 0;
            OutputPickup.enqueue(clicks, open, slot, dest, transfer, false);
            return Status.RUNNING;
        }
        HeadlessContainerHelper.closeServerContainerSafely(mc);
        return next();
    }

    public int received() { return wanted == null ? -1 : received; }
    public int visited() { return index; }
    public int withoutSettings() { return withoutSettings; }

    private int count(List<Slot> slots) {
        return slots.stream().mapToInt(s -> MachineTransfer.count(s.getStack(), pending)).sum();
    }

    private Status next() {
        index++;
        visit = null;
        config = null;
        window = null;
        reading = null;
        if (wanted != null && remaining <= 0) index = route.size();
        return index == route.size() ? Status.DONE : Status.RUNNING;
    }

    private Status fail(String message) {
        failure = message + "  " + route.get(index).pos;
        return Status.FAILED;
    }

    @Override public void cancel(Minecraft mc) {
        clicks.clear();
        if (visit != null) visit.cancel(mc);
        if (window != null && window == HeadlessContainerHelper.getOpenServerContainer(mc))
            HeadlessContainerHelper.closeServerContainerSafely(mc);
    }

    @Override public String getStatusText() {
        if (index == route.size()) return wanted == null ? zhEn("已读机器 ", "Read machines ") + route.size()
                : zhEn("已从出料口取回 ", "Collected from output ") + wanted.displayName + " × " + received;
        var s = route.get(index);
        return zhEn("检查机器 ", "Inspecting ") + (index + 1) + "/" + route.size() + "  " + s.displayName + " " + s.pos;
    }
    @Override public String getFailureReason() { return failure; }
}
