package com.gtnhrts.world;

import com.gtnhrts.building.projection.BlueprintCover;
import com.gtnhrts.building.projection.BlueprintSetup;
import com.gtnhrts.production.execution.gui.ContainerSlotAdapter;
import com.gtnhrts.production.execution.gui.FluidGuiHelper;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/** 仅记录本次连接上实际打开过的窗口。出料留在机器，不能当作可直接使用的仓库库存。 */
public final class MachineSurvey {
    private MachineSurvey() {}

    public record Tank(ItemKey fluid, int amount, int capacity, boolean input, boolean drainable) {
        public boolean has(String name) {
            return fluid != null && name.equals(fluid.getFluidName()) && amount > 0;
        }
    }

    public record Settings(ForgeDirection front, BlueprintSetup setup) {
        public static Settings read(NBTTagCompound tag) {
            if (!tag.hasKey("rtsCircuit", 99)) return null;
            boolean bus = tag.getBoolean("rtsCircuitOnly");
            var front = ForgeDirection.getOrientation(tag.getInteger(bus ? "mFacing" : "mMainFacing"));
            var output = bus ? ForgeDirection.UNKNOWN : ForgeDirection.getOrientation(tag.getInteger("mFacing"));
            return new Settings(front, BlueprintSetup.controls(tag, output, BlueprintCover.read(tag, UnaryOperator.identity())));
        }
    }

    public record Reading(BlockPos3 pos, int meta, long time, boolean running,
                          Map<ItemKey, Integer> inputs, Map<ItemKey, Integer> outputs,
                          List<Tank> tanks, Settings settings) {
        public int fluid(String name, boolean input) {
            return tanks.stream().filter(t -> t.input == input && t.has(name)).mapToInt(Tank::amount).sum();
        }
    }

    public record Change(WorldStation machine, Settings before, Settings after) {
        public Change {
            if (before == null || after == null || machine == null || machine.metaTileId < 0)
                throw new IllegalArgumentException("Missing configuration");
        }
        public boolean needed() { return !same(before, after); }
        public Change reversed() { return new Change(machine, after, before); }
    }

    public static boolean same(Settings a, Settings b) {
        return a == b || a != null && b != null && a.front == b.front && BlueprintSetup.sameSettings(a.setup, b.setup);
    }

    public static boolean sameCovers(Settings a, Settings b) {
        return a.setup.covers.size() == b.setup.covers.size() && a.setup.covers.stream()
                .allMatch(c -> b.setup.covers.stream().anyMatch(d -> c.side == d.side && c.matches(d.stack)));
    }

    public static Settings withCircuit(Settings value, int circuit) {
        if (circuit < -1 || circuit == 0 || circuit > 24) throw new IllegalArgumentException("Circuit");
        var old = value.setup;
        return new Settings(value.front, new BlueprintSetup(circuit, old.fluids, old.items, old.working,
                old.muffled, old.outputFacing, old.sides, old.covers, old.disabledInputs));
    }

    private static final Map<BlockPos3, Change> backups = new HashMap<>();

    public static Change undo(WorldStation station) {
        var change = backups.get(station.pos);
        return change != null && change.machine.metaTileId == station.metaTileId ? change.reversed() : null;
    }

    public static void remember(Change change) { backups.put(change.machine.pos, change); }

    private static final Map<BlockPos3, Reading> visits = new HashMap<>();

    static void clear() { visits.clear(); backups.clear(); }
    public static void forget(BlockPos3 pos) { visits.remove(pos); }

    public static Reading last(WorldStation station) {
        if (station == null) return null;
        var reading = visits.get(station.pos);
        return reading != null && reading.meta == station.metaTileId ? reading : null;
    }

    private static Map<ItemKey, Integer> contents(List<Slot> slots) {
        Map<ItemKey, Integer> result = new LinkedHashMap<>();
        for (Slot slot : slots) {
            var stack = slot.getStack();
            if (stack == null || stack.stackSize <= 0) continue;
            var item = ItemKeyAdapter.fromStack(stack);
            if (item != null) result.merge(item, stack.stackSize, Integer::sum);
        }
        return Map.copyOf(result);
    }

    public static Reading read(WorldStation station, Container open, TileEntity tile, ContainerSlotAdapter slots) {
        var tanks = new ArrayList<Tank>();
        for (var handler : FluidGuiHelper.findFluidHandlers(open)) {
            var stack = handler.getValue();
            var tank = handler.getFluidTank();
            var key = stack == null || stack.getFluid() == null ? null
                    : ItemKey.fluid(stack.getFluid().getName(), stack.getLocalizedName());
            tanks.add(new Tank(key, stack == null ? 0 : stack.amount, tank == null ? 0 : tank.getCapacity(),
                    handler.canFillSlot(), handler.canDrainSlot()));
        }
        return new Reading(station.pos, station.metaTileId, Minecraft.getSystemTime(),
                GtMachineInspector.isMachineActive(tile), contents(slots.machineInputSlots),
                contents(slots.machineOutputSlots), List.copyOf(tanks), null);
    }

    public static void save(Reading r, Settings settings) {
        visits.put(r.pos, new Reading(r.pos, r.meta, r.time, r.running, r.inputs, r.outputs, r.tanks, settings));
    }
}
