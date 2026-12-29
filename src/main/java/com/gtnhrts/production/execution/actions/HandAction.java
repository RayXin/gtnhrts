package com.gtnhrts.production.execution.actions;

import com.gtnhrts.compat.Kitchen;
import com.gtnhrts.features.crops.CropsNhRegistryBridge;
import com.gtnhrts.features.crops.CropsNhPlanner;
import com.gtnhrts.world.PassiveBlacklistStore;
import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.navigation.api.Rotation;
import com.gtnhrts.production.execution.HeadlessContainerHelper;
import com.gtnhrts.production.execution.TaskManager;
import com.gtnhrts.production.execution.gui.ClickPrediction;
import com.gtnhrts.production.execution.gui.ClickReceipts;
import com.gtnhrts.production.recipe.ItemKeyAdapter;
import com.gtnhrts.production.recipe.MaterialReserves;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StationRegistry;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.util.ForgeDirection;

/** 一次方块交互或一段持续使用。原格和手持物都核实后才交换回来。 */
public final class HandAction implements IExecutionStep {
    private final BlockPos3 pos;
    private final ApproachFace approach;
    private final int source, duration;
    private final ItemStack sample;
    private final boolean sneak;
    private final IInventory rack;
    private final int rackIndex;
    private final ForgeDirection side;
    private final ItemStack rackBefore;
    private BlockUseReceipt receipt;
    private int original=-1, hand=-1, age, held, initialCount;
    private boolean sent, using, restoring;
    private ItemStack displaced, returning;
    private String failure="";

    public HandAction(Minecraft mc,BlockPos3 pos,ForgeDirection side,int source,boolean sneak,int duration,int rackSlot) {
        this.side=side;
        this.pos=pos;
        this.source=source;
        this.sneak=sneak;
        this.duration=duration;
        sample=ItemStack.copyItemStack(mc.thePlayer.inventory.mainInventory[source]);
        var tile=pos==null?null:mc.theWorld.getTileEntity(pos.x,pos.y,pos.z);
        boolean planting=tile!=null && CropsNhRegistryBridge.isCropStickTile(tile);
        if (planting) {
            var plot=CropsNhRegistryBridge.readPlotState(pos,tile);
            if (plot==null || !plot.isEmpty() || plot.weed || plot.crossCrop)
                throw new IllegalArgumentException("请选择没有杂草的空单作物架");
            if (sneak || CropsNhRegistryBridge.identifySeedCropId(sample)==null)
                throw new IllegalArgumentException("请指定可播种的种子，关闭潜行");
        }
        if (TaskManager.isReservedProductionHotbarSlot(source) || !planting && sample!=null &&
                (sample.getItem() instanceof ItemBlock || sample.getItem() instanceof ItemFood))
            throw new IllegalArgumentException("请使用普通工具或空手，放置和进食有专用动作");
        if (duration>0 && (sample==null || sample.getMaxItemUseDuration()<duration))
            throw new IllegalArgumentException("手中物品无法持续使用指定时长");
        approach=pos==null?null:new ApproachFace(mc,pos,side);
        if (!planting && tile!=null && (!Kitchen.kind(tile.getClass().getName()).equals("rack") || sneak))
            throw new IllegalArgumentException("设备请使用专用动作");
        rack=!planting && tile instanceof IInventory inventory?inventory:null;
        if (rack==null ? rackSlot!=-1 : rackSlot<0 || rackSlot>=rack.getSizeInventory())
            throw new IllegalArgumentException("请按 kitchen 返回的挂位填写 rackSlot");
        rackIndex=rackSlot;
        rackBefore=rack==null?null:ItemStack.copyItemStack(rack.getStackInSlot(rackIndex));
        if (rack!=null && ((sample==null)==(rackBefore==null) || source>=9 && sample==null))
            throw new IllegalArgumentException("取厨具请用空快捷栏格，归还请对准空挂位");
    }

    static int rackHalf(int meta,double x,double z) {
        double u=switch(meta) { case 2 -> x; case 3 -> 1-x; case 4 -> 1-z; case 5 -> z; default -> -1; };
        return u<0 || u>1 ? -1 : u>.5?0:1;
    }

    public boolean rack() { return rack!=null; }

    private InputOverrideHandler.AimHit rackAim(Minecraft mc) {
        int meta=mc.theWorld.getBlockMetadata(pos.x,pos.y,pos.z);
        var eye=InputOverrideHandler.getEyePosition(mc.thePlayer);
        for (double along:new double[]{.25,.75}) for (double depth:new double[]{.04,.96}) {
            double x=meta<4?along:depth, z=meta<4?depth:along;
            if (rackHalf(meta,x,z)!=rackIndex) continue;
            var rot=Rotation.lookAt(eye.xCoord,eye.yCoord,eye.zCoord,pos.x+x,pos.y+.65,pos.z+z);
            var hit=InputOverrideHandler.rayTraceFromEye(mc.theWorld,eye,rot,mc.playerController.getBlockReachDistance());
            if (hit==null || hit.typeOfHit!=net.minecraft.util.MovingObjectPosition.MovingObjectType.BLOCK
                    || hit.blockX!=pos.x || hit.blockY!=pos.y || hit.blockZ!=pos.z
                    || side!=ForgeDirection.UNKNOWN && hit.sideHit!=side.ordinal()) continue;
            double hx=hit.hitVec.xCoord-pos.x,hz=hit.hitVec.zCoord-pos.z;
            // 1.7.10 的方块使用包将命中坐标截断至 1/16 格，两端必须指向同一挂位。
            if (hit.hitVec.yCoord-pos.y>=.3125 && rackHalf(meta,hx,hz)==rackIndex
                    && rackHalf(meta,Math.floor(hx*16)/16,Math.floor(hz*16)/16)==rackIndex)
                return new InputOverrideHandler.AimHit(rot,hit);
        }
        return null;
    }

    private boolean permitted(Minecraft mc) {
        if (sample!=null && !MaterialReserves.get().available(mc,StationRegistry.get().collectAvailableStock(mc.thePlayer))
                .containsKey(ItemKeyAdapter.fromStack(sample))) return false;
        if (pos==null) return true;
        var access=StorageAccessConfig.get();
        var feet=InputOverrideHandler.getPlayerFeet(mc.thePlayer);
        var tile=mc.theWorld.getTileEntity(pos.x,pos.y,pos.z);
        if (CropsNhRegistryBridge.isCropStickTile(tile)) {
            var plot=CropsNhRegistryBridge.readPlotState(pos,tile);
            if (plot==null || !plot.isEmpty() || plot.weed || plot.crossCrop || mc.thePlayer.isSneaking()
                    || PassiveBlacklistStore.get().isBlacklisted(pos)) return false;
        }
        return access.allowsDirectTarget(mc.theWorld,pos) && (rack==null ||
                access.isStorageReadable(pos,feet) && (sample==null || access.isStorageWritable(pos,feet)));
    }

    private int count(Minecraft mc) {
        int n=0;
        for (var s:mc.thePlayer.inventory.mainInventory)
            if (s!=null && ClickPrediction.sameKind(rackBefore==null?sample:rackBefore,s)) n+=s.stackSize;
        return n;
    }

    private boolean observed(Minecraft mc,ItemStack current) {
        if (!receipt.connected(mc.getNetHandler()) || !receipt.answered()
                || !mc.theWorld.blockExists(pos.x,pos.y,pos.z)) return false;
        if (rack!=null) {
            if (mc.theWorld.getTileEntity(pos.x,pos.y,pos.z)!=rack) return false;
            var slot=rack.getStackInSlot(rackIndex);
            if (sample==null) return slot==null && count(mc)==initialCount+1;
            return slot!=null && ClickPrediction.sameKind(sample,slot) && slot.stackSize==1 && count(mc)==initialCount-1;
        }
        if (initialCount>0) {
            var plot=CropsNhRegistryBridge.readPlotState(pos,mc.theWorld.getTileEntity(pos.x,pos.y,pos.z));
            return plot!=null && CropsNhPlanner.cropIdMatches(plot.cropId,CropsNhRegistryBridge.identifySeedCropId(sample))
                    && count(mc)==initialCount-1;
        }
        return !approach.unchanged(mc) || !ClickPrediction.same(sample,current);
    }

    public boolean holds(Minecraft mc,KeyBinding binding) {
        return using && mc!=null && mc.thePlayer!=null && mc.gameSettings!=null
                && binding==mc.gameSettings.keyBindUseItem && mc.thePlayer.inventory.currentItem==hand
                && mc.thePlayer.isUsingItem() && mc.thePlayer.getItemInUse()==mc.thePlayer.getHeldItem();
    }

    @Override public Status tick(Minecraft mc) {
        var player=mc.thePlayer;
        var inv=player.inventory;
        if (ClickReceipts.live().unsettled()) return Status.RUNNING;
        if (!HeadlessContainerHelper.canUsePlayerInventory(mc)) return fail("玩家已打开窗口");
        if (restoring) {
            if (!ClickPrediction.same(returning,inv.mainInventory[source]) || !ClickPrediction.same(displaced,inv.mainInventory[hand]))
                return fail("未核实工具归位，请检查两格物品");
            return failure.isEmpty()?Status.DONE:Status.FAILED;
        }
        if (hand<0) {
            if (approach!=null) {
                var status=approach.tick(mc);
                if (status==Status.FAILED) return fail(approach.getFailureReason());
                if (status!=Status.DONE) return Status.RUNNING;
            }
            if (!ClickPrediction.same(sample,inv.mainInventory[source]) || player.isUsingItem() || !permitted(mc))
                return fail("物品、预留或权限已变化");
            original=inv.currentItem;
            if (source>=9) {
                if (!HeadlessContainerHelper.swapMainInventoryToHotbar(mc,source,original==8?7:8)) return fail("无法借用快捷栏");
                hand=inv.currentItem;
                displaced=ItemStack.copyItemStack(inv.mainInventory[source]);
            } else hand=source;
            inv.currentItem=hand;
            mc.playerController.updateController();
            return Status.RUNNING;
        }
        if (inv.currentItem!=hand) return fail("玩家已切换手持物品");
        var current=inv.getCurrentItem();
        if (!sent) {
            if (!ClickPrediction.same(current,sample) || !permitted(mc)) return finish(mc,"物品或权限已变化");
            if (approach!=null && approach.tick(mc)!=Status.DONE) return finish(mc,"目标面已改变");
            sent=true;
            if (duration>0) {
                mc.playerController.sendUseItem(player,mc.theWorld,current);
                using=player.isUsingItem();
                if (!using) return finish(mc,"物品未进入持续使用状态");
            } else {
                var aim=approach.aim();
                if (rack!=null) {
                    aim=rackAim(mc);
                    if (aim==null || !ClickPrediction.same(rackBefore,rack.getStackInSlot(rackIndex)))
                        return finish(mc,"锅架物品已变化");
                    initialCount=count(mc);
                } else if (CropsNhRegistryBridge.isCropStickTile(mc.theWorld.getTileEntity(pos.x,pos.y,pos.z))) {
                    initialCount=count(mc);
                }
                receipt=new BlockUseReceipt(mc.getNetHandler(),pos,aim.hit.sideHit);
                InputOverrideHandler.rightClickBlockWithSneak(mc,current,aim,sneak);
            }
            return Status.RUNNING;
        }
        if (duration>0) {
            if (!player.isUsingItem() || player.getItemInUse()!=current)
                return finish(mc,"物品提前结束使用");
            if (++held>=duration) return finish(mc,"");
        } else if (++age>=6 && observed(mc,current)) return finish(mc,"");
        else if (age>60) return finish(mc,"未确认方块或物品变化，勿重复点击");
        return Status.RUNNING;
    }

    private Status finish(Minecraft mc,String reason) {
        failure=reason;
        var inv=mc.thePlayer.inventory;
        stopUsing(mc);
        if (inv.currentItem!=hand) return fail("玩家已切换手持物品");
        inv.currentItem=original;
        mc.playerController.updateController();
        if (source<9) return failure.isEmpty()?Status.DONE:Status.FAILED;
        returning=ItemStack.copyItemStack(inv.mainInventory[hand]);
        if (!ClickPrediction.same(displaced,inv.mainInventory[source])
                || returning!=null && (sample==null || !CraftResultPickup.sameReturningTool(sample,returning)))
            return fail("物品已变化，请检查快捷栏");
        int id=HeadlessContainerHelper.findPlayerInventoryContainerSlot(mc,source);
        if (id<0) return fail("找不到工具原格");
        HeadlessContainerHelper.playerInventoryWindowClick(mc,id,hand,2);
        restoring=true;
        return Status.RUNNING;
    }

    private void stopUsing(Minecraft mc) {
        if (using && mc.thePlayer.inventory.currentItem==hand && mc.thePlayer.isUsingItem()
                && mc.thePlayer.getItemInUse()==mc.thePlayer.getHeldItem())
            mc.playerController.onStoppedUsingItem(mc.thePlayer);
        using=false;
    }

    @Override public void cancel(Minecraft mc) {
        if (approach!=null) approach.cancel(mc);
        if (mc==null || mc.thePlayer==null || mc.playerController==null) return;
        stopUsing(mc);
        if (original>=0 && mc.thePlayer.inventory.currentItem==hand) {
            mc.thePlayer.inventory.currentItem=original;
            mc.playerController.updateController();
        }
    }
    private Status fail(String message) { failure=message; return Status.FAILED; }
    @Override public String getFailureReason() { return failure; }
    @Override public String getStatusText() { return duration>0?"持续使用 "+held+"/"+duration:"操作方块 "+pos; }
}
