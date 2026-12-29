package com.gtnhrts.production.execution.actions;

import com.gtnhrts.production.execution.ProductionInventory;
import com.gtnhrts.production.execution.gui.ClickPrediction;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;

/**
 * TConstruct's client accepts a right click even when nothing happened on the server.
 * A second click on a stale table would take the cast. Only retry after the vanilla
 * block-use response (clicked block then adjacent block), plus a settling interval
 * with the same two table slots and no sign of a delivery. No synthetic packets.
 */
public final class CastingPickup {
    static final int SETTLE_TICKS = 12;
    static final int MAX_ATTEMPTS = 3;
    private final BlockUseReceipt receipt;
    private final ItemStack lower, upper;
    private final int before;
    private boolean changed;
    private int stableTicks;

    CastingPickup(Object link, BlockPos3 table, int side, IInventory slots, ItemStack[] bag) {
        receipt = new BlockUseReceipt(link,table,side);
        lower = ItemStack.copyItemStack(slots.getStackInSlot(0));
        upper = ItemStack.copyItemStack(slots.getStackInSlot(1));
        before = count(bag);
    }

    private int count(ItemStack[] bag) {
        int count = 0;
        for (ItemStack stack : ProductionInventory.slots(bag)) {
            if (ClickPrediction.sameKind(stack, upper == null ? lower : upper)) count += stack.stackSize;
        }
        return count;
    }

    boolean mayRetry(Object currentLink, IInventory slots, ItemStack[] bag, boolean idle) {
        changed |= !receipt.connected(currentLink) || !idle || !ClickPrediction.same(lower, slots.getStackInSlot(0))
                || !ClickPrediction.same(upper, slots.getStackInSlot(1)) || count(bag) != before;
        return !changed && receipt.answered() && ++stableTicks >= SETTLE_TICKS;
    }

    static boolean fits(ItemStack[] bag, ItemStack item) {
        if (item == null || item.stackSize <= 0) return false;
        int needed = item.stackSize;
        int limit = Math.min(64, item.getMaxStackSize());
        for (ItemStack stack : ProductionInventory.slots(bag)) {
            if (stack == null) needed -= limit;
            else if (stack.isStackable() && stack.isItemEqual(item) && ItemStack.areItemStackTagsEqual(stack, item))
                needed -= Math.max(0, limit - stack.stackSize);
            if (needed <= 0) return true;
        }
        return false;
    }
}
