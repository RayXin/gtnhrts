package com.gtnhrts.production.execution.actions;

import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.gui.ClickPrediction;
import com.gtnhrts.production.execution.gui.ClickReceipts;
import com.gtnhrts.production.execution.gui.GuiClickDriver;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;

/** 数量按件计算。只在原窗口核对来源、去向和光标，不对账面差额重新发点击。 */
public final class MoveStackAction implements IExecutionStep {
    private final Container window;
    private final Slot from, to;
    private final ItemStack source, target;
    private final int amount;
    private final GuiClickDriver clicks = new GuiClickDriver();
    private int wait;
    private boolean sent, returning, denied;
    private int confirmed;
    private ItemStack remainder;
    private int placed;

    public static MoveStackAction inBag(Minecraft mc, int from, int to, int amount) {
        if (!HeadlessContainerHelper.canUsePlayerInventory(mc)) throw new IllegalArgumentException("请先关闭窗口");
        var bag = mc.thePlayer.inventoryContainer;
        return new MoveStackAction(mc,bag,bagSlot(mc,bag,from),bagSlot(mc,bag,to),amount);
    }

    public static Slot bagSlot(Minecraft mc,Container window,int index) {
        if (index>=0 && index<36 && !TaskManager.isReservedProductionHotbarSlot(index))
            for (Slot slot : window.inventorySlots) if (slot!=null && slot.inventory==mc.thePlayer.inventory
                    && slot.getSlotIndex()==index) return slot;
        throw new IllegalArgumentException("背包格不可用 "+index);
    }

    MoveStackAction(Minecraft mc, Container window, Slot from, Slot to, int amount) {
        this.window = window;
        this.from = from;
        this.to = to;
        this.amount = amount;
        source = ItemStack.copyItemStack(from.getStack());
        target = ItemStack.copyItemStack(to.getStack());
        if (from==to) throw new IllegalArgumentException("来源格和目标格相同");
        if (source==null || amount<=0 || source.stackSize<amount)
            throw new IllegalArgumentException("来源格只有 "+size(source)+" 件，需要 "+amount+" 件");
        if (!to.isItemValid(source)) throw new IllegalArgumentException("目标格不接受该物品 "+to.getSlotIndex());
        if (target!=null && !ClickPrediction.sameKind(source,target))
            throw new IllegalArgumentException("目标格已有其他物品，含损伤值或标签不同");
        int space=Math.min(to.getSlotStackLimit(),source.getMaxStackSize())-size(target);
        if (amount>space) throw new IllegalArgumentException("目标格只能再放 "+space+" 件");
    }

    private static int size(ItemStack stack) { return stack==null?0:stack.stackSize; }

    /** 拒绝后服务器已同步整窗与光标。只有原两格和光标严格守恒时才允许把余量放回来源。 */
    public boolean reconcileCursor(Minecraft mc) {
        if (returning || !sent || mc.thePlayer.openContainer!=window || HeadlessContainerHelper.isPlayerOwnedWindow(mc)
                || window.getSlot(from.slotNumber)!=from || window.getSlot(to.slotNumber)!=to) return false;
        var held=mc.thePlayer.inventory.getItemStack();
        if (!ClickPrediction.sameKind(held,source) || held.stackSize<=0 || !from.isItemValid(held)
                || from.getHasStack() && !ClickPrediction.sameKind(from.getStack(),source)
                || to.getHasStack() && !ClickPrediction.sameKind(to.getStack(),source)) return false;
        int gain=size(to.getStack())-size(target);
        if (gain<0 || gain>amount || size(from.getStack())+held.stackSize+gain!=source.stackSize) return false;
        clicks.clear();
        returning=true;
        placed=gain;
        remainder=held.copy();
        return true;
    }

    @Override public Status tick(Minecraft mc) {
        if (window!=mc.thePlayer.openContainer || HeadlessContainerHelper.isPlayerOwnedWindow(mc)
                || window.getSlot(from.slotNumber)!=from || window.getSlot(to.slotNumber)!=to)
            throw new ClickReceipts.Hold("窗口已变化，核对物品后再继续");
        var held = mc.thePlayer.inventory.getItemStack();
        if (remainder!=null) {
            var dst=to.getStack();
            var src=from.getStack();
            if (!ClickPrediction.same(remainder,held) || !from.isItemValid(remainder)
                    || size(dst)!=size(target)+placed || dst!=null && !ClickPrediction.sameKind(dst,source)
                    || size(src)+size(remainder)+placed!=source.stackSize || src!=null && !ClickPrediction.sameKind(src,source))
                throw new ClickReceipts.Hold("原格或光标已变化，停止归还");
            clicks.enqueueLeftClick(window,from.slotNumber);
            remainder=null;
        }
        if (!sent) {
            if (held!=null || !ClickPrediction.same(source,from.getStack()) || !ClickPrediction.same(target,to.getStack()))
                throw new ClickReceipts.Hold("物品已变动，停止搬运");
            // 只有 TaskManager 执行容器操作期间，BogoSorter 才会让槽位返回实际取出权限。
            if (!from.canTakeStack(mc.thePlayer)) {
                denied=true;
                return Status.FAILED;
            }
            clicks.enqueueMoveExact(window,from,to,amount);
            sent=true;
        }
        if (!clicks.isIdle()) {
            clicks.tick(mc);
            return Status.RUNNING;
        }
        var src = from.getStack();
        var dst = to.getStack();
        int moved=returning?placed:amount;
        if (held==null && (src==null || ClickPrediction.sameKind(source,src)) && (dst==null || ClickPrediction.sameKind(source,dst))
                && size(src)==source.stackSize-moved && size(dst)==size(target)+moved) {
            confirmed=moved;
            return moved==amount?Status.DONE:Status.FAILED;
        }
        if (++wait>40) throw new ClickReceipts.Hold("未确认两端数量，检查背包和光标");
        return Status.RUNNING;
    }

    public int received() { return confirmed; }
    @Override public String getFailureReason() { return denied?"来源格不允许取出":"已归还光标余量，实际移转 "+confirmed+"/"+amount; }
    @Override public void cancel(Minecraft mc) { clicks.clear(); }
    @Override public String getStatusText() { return confirmed==amount?"已核对两端数量":"正在分堆"; }
}
