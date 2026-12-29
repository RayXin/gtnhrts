package com.gtnhrts.production.execution.actions;

import com.gtnhrts.world.BlockPos3;
import net.minecraftforge.common.util.ForgeDirection;

import java.lang.ref.WeakReference;

/** 原版右键处理后依次同步命中的方块和该面外侧的邻格。回包只能证明已处理，实际效果仍由动作核对。 */
public final class BlockUseReceipt {
    private static volatile WeakReference<BlockUseReceipt> active=new WeakReference<>(null);
    private final Object link;
    private final BlockPos3 target, adjacent;
    private boolean sawTarget;
    private volatile boolean answered;

    BlockUseReceipt(Object link,BlockPos3 target,int side) {
        this.link=link;
        this.target=target;
        var face=ForgeDirection.getOrientation(side);
        adjacent=target.offset(face.offsetX,face.offsetY,face.offsetZ);
        active=new WeakReference<>(this);
    }

    public static void blockChanged(Object link,int x,int y,int z) {
        var receipt=active.get();
        if (receipt==null || receipt.answered || !receipt.connected(link)) return;
        if (receipt.sawTarget && matches(receipt.adjacent,x,y,z)) receipt.answered=true;
        receipt.sawTarget=matches(receipt.target,x,y,z);
    }

    private static boolean matches(BlockPos3 pos,int x,int y,int z) {
        return pos.x==x && pos.y==y && pos.z==z;
    }

    boolean connected(Object current) { return link!=null && current==link; }
    boolean answered() { return answered; }
}
