package com.gtnhrts.production.execution.actions;

import com.gtnhrts.navigation.NavigationEngine;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.gui.ChestWindowSync;
import com.gtnhrts.production.execution.gui.ClickPrediction;
import com.gtnhrts.production.execution.gui.ClickReceipts;
import com.gtnhrts.production.execution.gui.ContainerSlotAdapter;
import com.gtnhrts.production.execution.gui.GuiClickDriver;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.gtnhrts.client.RtsI18n.zhEn;

final class ChestSortAction implements IExecutionStep {
    private final BlockPos3 pos;
    private final TileEntity tile;
    private final boolean sort;
    private final WalkAndOpenAction walk;
    private final GuiClickDriver clicks = new GuiClickDriver();
    private Container window;
    private int ticks, attempts;
    private String error = "";
    private Slot from, to;
    private ItemStack afterFrom, afterTo;
    final Map<ItemKey, ItemStack> samples = new LinkedHashMap<>();
    final Map<ItemKey, Integer> stock = new LinkedHashMap<>();
    private final Map<String, String> orderKeys = new LinkedHashMap<>();
    int empty, localOnly;

    WarehouseLayout.Box box() {
        var used = new java.util.EnumMap<WarehouseLayout.Group, Integer>(WarehouseLayout.Group.class);
        stock.forEach((key, count) -> {
            if (count > 0) {
                int limit = samples.get(key).getMaxStackSize();
                used.merge(WarehouseLayout.group(key), (count - 1) / limit + 1, Integer::sum);
            }
        });
        return new WarehouseLayout.Box(pos, empty + used.values().stream().mapToInt(Integer::intValue).sum(), used);
    }

    private String orderKey(ItemStack stack) {
        String id = ItemKeyAdapter.getCachedRegistryId(stack.getItem()) + "#" + stack.getItemDamage() + "#" + stack.getTagCompound();
        return orderKeys.computeIfAbsent(id, k -> {
            var key = ItemKeyAdapter.fromStack(stack);
            var group = key == null ? WarehouseLayout.Group.OTHER : WarehouseLayout.group(key);
            return group.name() + "#" + k;
        });
    }

    ChestSortAction(BlockPos3 pos, TileEntity tile, boolean sort) {
        this.pos = pos;
        this.tile = tile;
        this.sort = sort;
        walk = WalkAndOpenAction.storage(pos, getStatusText(), null);
    }

    @Override public Status tick(Minecraft mc) {
        if (tile.isInvalid() || tile != mc.theWorld.getTileEntity(pos.x, pos.y, pos.z))
            return fail(mc, zhEn("箱子已经改变", "Chest changed"));
        if (window == null) {
            Status state = walk.tick(mc);
            if (state == Status.FAILED) return fail(mc, walk.getFailureReason());
            if (state == Status.RUNNING) return state;
            window = HeadlessContainerHelper.getOpenServerContainer(mc);
        }
        if (window == null || window != HeadlessContainerHelper.getOpenServerContainer(mc))
            return fail(mc, zhEn("箱子窗口已关闭", "Chest window closed"));
        if (!ChestWindowSync.received(window))
            return ++ticks < 100 ? Status.RUNNING : fail(mc, zhEn("箱子没有同步", "Chest did not sync"));
        if (!clicks.isIdle()) {
            clicks.tick(mc);
            return Status.RUNNING;
        }
        if (mc.thePlayer.inventory.getItemStack() != null || from != null
                && (!ClickPrediction.same(afterFrom, from.getStack()) || !ClickPrediction.same(afterTo, to.getStack())))
            throw new ClickReceipts.Hold(zhEn("整理数量有变，请核对箱子和光标", "Check the changed slots and cursor"));
        from = null;
        var slots = new ArrayList<Slot>();
        var contents = new ArrayList<ChestOrder.Stack>();
        for (Object obj : window.inventorySlots) {
            if (!(obj instanceof Slot slot) || !ContainerSlotAdapter.isCountableStorageSlot(slot)
                    || !slot.canTakeStack(mc.thePlayer)) continue;
            ItemStack s = slot.getStack();
            // 无限箱中大于物品堆叠上限的槽不能按普通左键整叠拿起。
            if (s != null && (s.stackSize <= 0 || s.stackSize > s.getMaxStackSize()
                    || s.stackSize > slot.getSlotStackLimit() || !slot.isItemValid(s))) continue;
            slots.add(slot);
            if (sort) contents.add(s == null ? null : new ChestOrder.Stack(orderKey(s), s.stackSize,
                    Math.min(s.getMaxStackSize(), slot.getSlotStackLimit())));
        }
        if (slots.isEmpty()) return fail(mc, zhEn("未发现可整理的格子", "No usable slots"));
        ChestOrder.Move move = sort ? ChestOrder.next(contents) : null;
        if (move == null) {
            if (!StationRegistry.get().recordInspectedInventory(pos, window))
                return fail(mc, zhEn("无法核实箱内物品", "Could not verify chest contents"));
            for (Slot slot : slots) {
                var stack = slot.getStack();
                if (stack == null) { empty++; continue; }
                if (stack.hasTagCompound() || stack.getMaxStackSize() <= 1
                        || stack.getMaxStackSize() > slot.getSlotStackLimit()) { localOnly++; continue; }
                var key = ItemKeyAdapter.fromStack(stack);
                if (key != null && !key.isFluid()) {
                    stock.merge(key, stack.stackSize, Integer::sum);
                    samples.putIfAbsent(key, stack.copy());
                } else localOnly++;
            }
            orderKeys.clear();
            HeadlessContainerHelper.closeServerContainerSafely(mc);
            return Status.DONE;
        }
        if (++attempts > 3 * slots.size()) return fail(mc, zhEn("箱内物品一直在变化", "Chest keeps changing"));
        from = slots.get(move.from());
        to = slots.get(move.to());
        ItemStack a = from.getStack(), b = to.getStack();
        if (!to.isItemValid(a) || move.count() > to.getSlotStackLimit()
                || move.swap() && (!from.isItemValid(b) || b.stackSize > from.getSlotStackLimit()))
            return fail(mc, zhEn("目标格不接受该物品", "Slot does not accept this item"));
        afterTo = a.copy();
        if (move.swap()) {
            afterFrom = b.copy();
            clicks.enqueueLeftClick(window, from.slotNumber);
            clicks.enqueueLeftClick(window, to.slotNumber);
            clicks.enqueueLeftClick(window, from.slotNumber);
        } else {
            afterTo.stackSize = (b == null ? 0 : b.stackSize) + move.count();
            afterFrom = a.stackSize == move.count() ? null : a.copy();
            if (afterFrom != null) afterFrom.stackSize -= move.count();
            clicks.enqueueMoveExact(window, from, to, move.count());
        }
        return Status.RUNNING;
    }

    private Status fail(Minecraft mc, String reason) {
        if (!clicks.isIdle() || mc.thePlayer.inventory.getItemStack() != null)
            throw new ClickReceipts.Hold(zhEn("箱子已变化，请检查光标", "Chest changed. Check cursor"));
        error = reason;
        cancel(mc);
        return Status.FAILED;
    }

    @Override public String getStatusText() {
        return (sort ? zhEn("整理箱子 ", "Organizing chest ") : zhEn("查看存货 ", "Checking stock ")) + pos;
    }
    @Override public String getFailureReason() { return error; }
    @Override public void cancel(Minecraft mc) {
        clicks.clear();
        walk.cancel(mc);
        NavigationEngine.get().cancel();
        if (mc != null && mc.thePlayer != null && mc.thePlayer.inventory.getItemStack() == null
                && window != null && HeadlessContainerHelper.getOpenServerContainer(mc) == window)
            HeadlessContainerHelper.closeServerContainerSafely(mc);
    }
}
