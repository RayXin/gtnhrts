package com.gtnhrts.production.execution.gui;

import com.gtnhrts.interaction.click.ContainerSlotAdapter;
import com.gtnhrts.interaction.click.GuiClickDriver;
import com.gtnhrts.production.execution.actions.IExecutionStep.Status;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import gregtech.api.util.GTModHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;

import java.util.function.Predicate;

import static com.gtnhrts.client.RtsI18n.zhEn;

/** 只处理一次开窗。核对转移后的两边槽位，电池在机器中放电时 NBT 会立即改变。 */
public final class MachineBattery {
    private int wait;
    private Slot source, port, returnSlot;
    private ItemStack battery, depleted;
    private String error = "";

    public static boolean compatible(ItemStack stack, int tier) {
        if (stack == null) return false;
        var id = ItemKeyAdapter.getCachedRegistryId(stack.getItem());
        return (id.startsWith("gregtech:gt.metaitem.") || id.startsWith("IC2:itemBat"))
                && GTModHandler.isChargerItem(stack) && GTModHandler.isElectricItem(stack, (byte) tier);
    }

    public static boolean charged(ItemStack stack, int tier, int requiredEU) {
        return compatible(stack, tier) && stack.stackSize == 1 && GTModHandler.canUseElectricItem(stack, requiredEU);
    }

    public static boolean depleted(Slot port, int tier) {
        return port != null && port.getHasStack() && port.getStack().stackSize == 1
                && compatible(port.getStack(), tier) && !charged(port.getStack(), tier, 1);
    }

    /** 仅对公共机器调用。旧电池回到背包且确认槽位腾空后，才装备用电池。 */
    public static MachineBattery replacement(Minecraft mc, ContainerSlotAdapter slots, int tier, Predicate<ItemStack> spare) {
        Slot port = slots.batterySlot;
        if (!depleted(port, tier) || !port.canTakeStack(mc.thePlayer)) return null;
        var next = new MachineBattery();
        next.source = slots.playerSlots.stream().filter(s -> charged(s.getStack(), tier, 1)
                && port.isItemValid(s.getStack()) && s.canTakeStack(mc.thePlayer) && spare.test(s.getStack()))
                .findFirst().orElse(null);
        next.returnSlot = slots.playerSlots.stream().filter(s -> !s.getHasStack() && s.isItemValid(port.getStack()))
                .findFirst().orElse(null);
        if (next.source == null || next.returnSlot == null) return null;
        next.depleted = port.getStack().copy();
        next.battery = next.source.getStack().copy();
        return next;
    }

    public Status install(Minecraft mc, Container window, ContainerSlotAdapter slots, GuiClickDriver clicks, int tier, int requiredEU) {
        if (!clicks.isIdle() || !clicks.ensureCursorEmpty(mc, window)) {
            clicks.tick(mc);
            return Status.RUNNING;
        }
        if (++wait < 5) return Status.RUNNING;
        if (port == null) {
            port = slots.batterySlot;
            if (port == null) return fail(zhEn("这台机器没有可用电池槽", "No battery slot on this machine"));
            if (depleted != null) {
                if (!ItemStack.areItemStacksEqual(port.getStack(), depleted) || returnSlot.getHasStack()
                        || !ItemStack.areItemStacksEqual(source.getStack(), battery))
                    return fail(zhEn("电池或背包已变化，请核对", "Check battery and backpack"));
                clicks.enqueueMoveExact(window, port, returnSlot, 1);
                wait = 0;
                return Status.RUNNING;
            } else if (!port.getHasStack()) {
                source = slots.playerSlots.stream().filter(s -> charged(s.getStack(), tier, requiredEU) && s.canTakeStack(mc.thePlayer)
                        && port.isItemValid(s.getStack())).findFirst().orElse(null);
                if (source == null) return fail(zhEn("请准备一枚同电压的已充电电池", "Provide a charged battery of the same tier"));
                battery = source.getStack().copy();
                clicks.enqueueMoveExact(window, source, port, 1);
                wait = 0;
                return Status.RUNNING;
            }
        }
        if (depleted != null) {
            if (port.getHasStack() || !ItemStack.areItemStacksEqual(returnSlot.getStack(), depleted)
                    || !ItemStack.areItemStacksEqual(source.getStack(), battery)) {
                if (wait < 40) return Status.RUNNING;
                return fail(zhEn("请核对取回的空电池", "Check the returned empty battery"));
            }
            depleted = null;
            clicks.enqueueMoveExact(window, source, port, 1);
            wait = 0;
            return Status.RUNNING;
        }
        if (!charged(port.getStack(), tier, 1) || battery != null && (source.getHasStack()
                || port.getStack().getItem() != battery.getItem())) {
            if (battery != null && wait < 40) return Status.RUNNING;
            return fail(zhEn("请核对机器里的电池和电量", "Check the machine battery and charge"));
        }
        return Status.DONE;
    }

    public String error() { return error; }
    private Status fail(String reason) { error = reason; return Status.FAILED; }
}
