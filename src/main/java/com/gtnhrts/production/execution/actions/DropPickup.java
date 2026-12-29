package com.gtnhrts.production.execution.actions;

import com.gtnhrts.production.execution.gui.ClickPrediction;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;

import java.util.ArrayList;
import java.util.List;

/** 只计入出发时看到的同类掉落物，消失或寻路结束均不能代替背包增量。 */
public final class DropPickup implements IExecutionStep {
    private record Expected(ItemStack sample,int before) {}
    private final List<Expected> items=new ArrayList<>();
    private final CollectDropsAction collect;
    private int received, requested, settling;
    private boolean stopped;

    public DropPickup(Minecraft mc, BlockPos3 p, int r) {
        collect=new CollectDropsAction(p,r);
        var bounds=AxisAlignedBB.getBoundingBox(p.x-r,p.y-1.5,p.z-r,p.x+r+1,p.y+2.5,p.z+r+1);
        for (Object obj:mc.theWorld.getEntitiesWithinAABB(EntityItem.class,bounds)) {
            var drop=(EntityItem)obj;
            if (drop.isDead || drop.isInWater() || drop.isBurning() || drop.delayBeforeCanPickup>40
                    || drop.func_145798_i()!=null && !drop.func_145798_i().equals(mc.thePlayer.getCommandSenderName())) continue;
            var stack=drop.getEntityItem();
            if (stack==null || stack.stackSize<=0) continue;
            requested+=stack.stackSize;
            var same=items.stream().filter(it->ClickPrediction.sameKind(it.sample,stack)).findFirst();
            if (same.isPresent()) same.get().sample.stackSize+=stack.stackSize;
            else items.add(new Expected(stack.copy(),count(mc,stack)));
        }
    }

    private static int count(Minecraft mc,ItemStack sample) {
        int n=0;
        for (var stack:mc.thePlayer.inventory.mainInventory)
            if (ClickPrediction.sameKind(sample,stack)) n+=stack.stackSize;
        return n;
    }

    @Override public Status tick(Minecraft mc) {
        if (items.isEmpty()) return Status.FAILED;
        received=0;
        for (var item:items) received+=Math.min(item.sample.stackSize,Math.max(0,count(mc,item.sample)-item.before));
        if (received==requested) { collect.cancel(mc); return Status.DONE; }
        if (!stopped) stopped=collect.tick(mc)!=Status.RUNNING;
        return stopped && ++settling>20?Status.FAILED:Status.RUNNING;
    }

    public int received() { return received; }
    public int requested() { return requested; }
    @Override public String getStatusText() { return "拾取 "+received+"/"+requested; }
    @Override public String getFailureReason() { return requested==0?"附近没有可拾取的物品":"未收齐，请检查空位和掉落位置"; }
    @Override public void cancel(Minecraft mc) { collect.cancel(mc); }
}
