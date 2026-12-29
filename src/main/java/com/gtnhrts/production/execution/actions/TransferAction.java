package com.gtnhrts.production.execution.actions;

import com.gtnhrts.compat.Kitchen;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.gui.ChestWindowSync;
import com.gtnhrts.production.execution.gui.ClickReceipts;
import com.gtnhrts.production.execution.gui.ContainerSlotAdapter;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.MaterialReserves;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerChest;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;

/** 每次只搬一对实物格。前一对完成后再查库存和权限，避免服务器调序后沿用旧格号。 */
public final class TransferAction implements IExecutionStep {
    private final BlockPos3 pos;
    private final TileEntity tile;
    private final ItemKey physical;
    private ItemKey stockKey;
    private final String tag;
    private final boolean deposit;
    private final int amount;
    private final WalkAndOpenAction open;
    private Container window;
    private int received, wait;
    private MoveStackAction move;
    private String failure="";

    public TransferAction(Minecraft mc,BlockPos3 pos,ItemKey key,String tag,int amount,boolean deposit) {
        this.pos=pos;
        physical=stockKey=key;
        this.tag=tag;
        this.deposit=deposit;
        this.amount=amount;
        tile=mc.theWorld.getTileEntity(pos.x,pos.y,pos.z);
        if (tile==null || !(tile instanceof TileEntityChest) && !Kitchen.storage(Kitchen.kind(tile.getClass().getName()))
                || !allowed(mc)) throw new IllegalArgumentException("请选择获准使用的箱子、冰箱或橱柜");
        open=WalkAndOpenAction.storage(pos,"定量移转",null);
    }

    private boolean allowed(Minecraft mc) {
        var access=StorageAccessConfig.get();
        var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        if (tile.isInvalid() || !mc.theWorld.blockExists(pos.x,pos.y,pos.z)
                || mc.theWorld.getTileEntity(pos.x,pos.y,pos.z)!=tile || !access.allowsFieldChange(pos)) return false;
        var other=tile instanceof TileEntityChest ? StationRegistry.findPairedDoubleChestPos(mc.theWorld,pos) : Kitchen.partner(tile);
        return allowed(access,pos,feet) && (other==null || allowed(access,other,feet));
    }

    private boolean allowed(StorageAccessConfig access,BlockPos3 p,BlockPos3 feet) {
        return access.isStorageReadable(p,feet,stockKey) && (!deposit || access.isStorageWritable(p,feet));
    }

    private boolean matches(ItemStack stack) {
        return stack!=null && physical.registryId.equals(ItemKeyAdapter.getCachedRegistryId(stack.getItem()))
                && physical.meta==stack.getItemDamage() && tag.equals(stack.hasTagCompound()?stack.getTagCompound().toString():"");
    }

    private static boolean bag(Minecraft mc,Slot s) {
        return s.inventory==mc.thePlayer.inventory && s.getSlotIndex()>=0 && s.getSlotIndex()<36
                && !TaskManager.isReservedProductionHotbarSlot(s.getSlotIndex());
    }

    private MoveStackAction next(Minecraft mc) {
        for (Slot src:window.inventorySlots) {
            if (!(deposit?bag(mc,src):ContainerSlotAdapter.isCountableStorageSlot(src))
                    || !matches(src.getStack()) || !src.canTakeStack(mc.thePlayer)) continue;
            // 匠魂工具在实物格里保留损伤值，库存和任务预留则按部件材质计数。
            stockKey=ItemKeyAdapter.fromStack(src.getStack());
            if (stockKey==null || !allowed(mc)) return null;
            for (Slot dst:window.inventorySlots) {
                if (!(deposit?ContainerSlotAdapter.isCountableStorageSlot(dst):bag(mc,dst))
                        || dst.getHasStack() && !matches(dst.getStack()) || !dst.isItemValid(src.getStack())) continue;
                int room=Math.min(src.getStack().getMaxStackSize(),dst.getSlotStackLimit())-(dst.getHasStack()?dst.getStack().stackSize:0);
                int n=Math.min(Math.min(room,amount-received),src.getStack().stackSize);
                if (n>0) return new MoveStackAction(mc,window,src,dst,n);
            }
        }
        return null;
    }

    @Override public Status tick(Minecraft mc) {
        if (!allowed(mc)) return fail("目标或权限已改变");
        if (window==null) {
            var state=open.tick(mc);
            if (state==Status.FAILED) return fail(open.getFailureReason());
            if (state!=Status.DONE) return Status.RUNNING;
            window=HeadlessContainerHelper.getOpenServerContainer(mc);
        }
        if (window==null || window!=HeadlessContainerHelper.getOpenServerContainer(mc)
                || HeadlessContainerHelper.isPlayerOwnedWindow(mc) || !(tile instanceof TileEntityChest
                ?window.getClass()==ContainerChest.class:Kitchen.matches(tile,window))) return fail("储物窗口已改变");
        if (!ChestWindowSync.received(window)) return ++wait<100?Status.RUNNING:fail("未收到完整库存");
        if (ClickReceipts.live().unsettled()) return Status.RUNNING;
        if (move!=null) {
            var status=move.tick(mc);
            if (status==Status.FAILED) {
                received+=move.received();
                StationRegistry.get().recordInspectedInventory(pos,window);
                return fail(move.getFailureReason());
            }
            if (status!=Status.DONE) return status;
            received+=move.received();
            move=null;
        }
        if (mc.thePlayer.inventory.getItemStack()!=null) throw new ClickReceipts.Hold("请在当前窗口核对光标");
        var registry=StationRegistry.get();
        if (!registry.recordInspectedInventory(pos,window)) return fail("库存无法核实");
        if (received==amount) {
            HeadlessContainerHelper.closeServerContainerSafely(mc);
            return Status.DONE;
        }
        move=next(mc);
        if (move==null) return fail("来源不可用或目标没有空位");
        var available=MaterialReserves.get().available(mc,registry.collectAvailableStock(mc.thePlayer));
        if (available.getOrDefault(stockKey,0)<amount-received) return fail("库存不足或物品已预留");
        return Status.RUNNING;
    }

    public boolean reconcileCursor(Minecraft mc) {
        return move!=null && allowed(mc) && move.reconcileCursor(mc);
    }

    public int received() { return received; }
    private Status fail(String why) { failure=why; return Status.FAILED; }
    @Override public String getFailureReason() { return failure; }
    @Override public String getStatusText() { return (deposit?"入库 ":"取回 ")+received+"/"+amount; }
    @Override public void cancel(Minecraft mc) {
        if (move!=null) move.cancel(mc);
        if (window==null) open.cancel(mc);
        else if (HeadlessContainerHelper.getOpenServerContainer(mc)==window) HeadlessContainerHelper.closeServerContainerSafely(mc);
    }
}
